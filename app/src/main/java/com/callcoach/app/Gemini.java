package com.callcoach.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Google Gemini API ile konuşur. Arka planda (ana iş parçacığı dışında) çağrılmalı.
 * - Model yoğunsa (503/500) birkaç kez bekleyip tekrar dener, sonra hesabında açık olan başka bir "flash" modele geçer.
 * - Kota dolduysa (429) önce ücretsiz sınırı geniş "flash-lite" modellere geçer; sınır dakikalıksa bekleyip bir kez daha dener.
 *   Günlük kotası biten model, kota sıfırlanana kadar tekrar denenmez.
 * - Model kapatıldıysa (404) Google'ın önerdiği modele kalıcı olarak geçer.
 */
public class Gemini {
    private final String key;
    private String model;
    private Store store;
    private boolean switched = false;

    private static volatile List<String> modelCache;   // hesabın kullanabildiği modeller (bir kez sorulur)
    /** Günlük kotası dolan modeller → dolduğu kota günü (Google'ın saatine göre). */
    private static final java.util.Map<String, String> usedUp = new java.util.concurrent.ConcurrentHashMap<>();

    public Gemini(String key, String model) {
        this.key = key;
        this.model = model;
    }

    /** Ayarlardaki anahtar ve modelle; Google bir model kapatıp yenisini önerirse ona geçer ve kaydeder. */
    public Gemini(Store store) {
        this(store.apiKey(), store.model());
        this.store = store;
    }

    static class HttpError extends Exception {
        final int code; final String body;
        HttpError(int code, String body, String msg) { super(msg); this.code = code; this.body = body; }
    }

    /**
     * @param system   sistem talimatı
     * @param contents [{role:"user"|"model", parts:[{text}]}]
     * @param json     cevap JSON olarak mı istensin
     */
    public String generate(String system, JSONArray contents, boolean json, double temperature) throws Exception {
        HttpError last = null;
        long minuteWait = -1;   // 0 veya üstü: dakikalık sınıra takıldık, bu kadar ms sonra tekrar denenebilir

        // 1) Asıl model: yoğunsa 2 sn ve 6 sn bekleyip tekrar dene
        long[] waits = {0, 2000, 6000};
        for (long w : waits) {
            if (isUsedUp(model)) break;
            if (w > 0) Thread.sleep(w);
            try {
                return call(model, system, contents, json, temperature);
            } catch (java.io.IOException e) {
                throw netError(e);
            } catch (HttpError e) {
                last = e;
                if (e.code == 429) {   // kota: burada bekleme, önce başka modeli dene
                    if (dailyQuota(e.body)) markUsedUp(model);
                    else minuteWait = retryDelayMs(e.body);
                    break;
                }
                if (e.code == 404 && !switched) {
                    String sug = suggestion(e.body);
                    if (sug != null) {
                        switched = true;
                        model = sug;
                        if (store != null) store.setModel(sug);
                        return generate(system, contents, json, temperature);
                    }
                }
                if (!busy(e.code)) throw friendly(e);
            }
        }

        // 2) Hâlâ olmuyor: hesabın kullanabildiği başka bir flash modeli dene (kalıcı değil)
        for (String alt : fallbacks()) {
            try {
                return call(alt, system, contents, json, temperature);
            } catch (java.io.IOException e) {
                throw netError(e);
            } catch (HttpError e) {
                if (last == null || last.code != 429) last = e;
                if (e.code == 429 && dailyQuota(e.body)) markUsedUp(alt);
                if (!busy(e.code) && e.code != 404 && e.code != 400 && e.code != 429) throw friendly(e);
            }
        }

        // 3) Asıl modelin sadece dakikalık sınırı dolduysa: süresi geçince bir kez daha dene
        if (minuteWait >= 0) {
            Thread.sleep(minuteWait);
            try {
                return call(model, system, contents, json, temperature);
            } catch (java.io.IOException e) {
                throw netError(e);
            } catch (HttpError e) {
                last = e;
                if (e.code == 429 && dailyQuota(e.body)) markUsedUp(model);
                else if (e.code == 429)
                    throw new Exception("Kısa sürede çok fazla istek gitti (Google'ın dakikalık sınırı). 1–2 dakika sonra \"Tekrar dene\"ye bas.");
            }
        }

        if (isUsedUp(model) || (last != null && last.code == 429))
            throw new Exception("Bugünkü ücretsiz yapay zekâ kotası doldu (Google sınırı). Saat " + resetTime() + " olunca sıfırlanır.");
        throw new Exception("Google'ın yapay zekâ servisi şu an çok yoğun. 1–2 dakika sonra \"Tekrar dene\"ye bas."
                + (last != null ? "\n(" + last.code + ")" : ""));
    }

    // ---- Kota ----

    private static final java.util.TimeZone QUOTA_ZONE = java.util.TimeZone.getTimeZone("America/Los_Angeles");

    /** Günlük kota mı (ya da bu modelin ücretsiz kotası hiç yok mu)? Değilse dakikalık sınırdır ve kısa sürede açılır. */
    private static boolean dailyQuota(String body) {
        return body.contains("PerDay") || java.util.regex.Pattern.compile("limit: 0\\b").matcher(body).find();
    }

    /** Google'ın önerdiği bekleme süresi; 5–60 sn arasında tutulur, belirtilmemişse 30 sn. */
    private static long retryDelayMs(String body) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"retryDelay\"\\s*:\\s*\"(\\d{1,6})").matcher(body);
        long sec = m.find() ? Long.parseLong(m.group(1)) + 1 : 30;
        return Math.max(5, Math.min(60, sec)) * 1000;
    }

    /** Google günlük kotayı Pasifik saatiyle gece yarısı sıfırlar. */
    private static String quotaDay() {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        f.setTimeZone(QUOTA_ZONE);
        return f.format(new java.util.Date());
    }

    private static boolean isUsedUp(String m) { return quotaDay().equals(usedUp.get(m)); }

    private static void markUsedUp(String m) { usedUp.put(m, quotaDay()); }

    /** Kotanın sıfırlanacağı an, telefonun saatiyle (ör. 11:00). */
    private static String resetTime() {
        java.util.Calendar c = java.util.Calendar.getInstance(QUOTA_ZONE);
        c.add(java.util.Calendar.DAY_OF_MONTH, 1);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(c.getTime());
    }

    private static Exception netError(java.io.IOException e) {
        if (e instanceof java.net.SocketTimeoutException)
            return new Exception("Cevap çok gecikti (internet yavaş olabilir). \"Tekrar dene\"ye bas.");
        return new Exception("İnternete bağlanılamadı. Bağlantını kontrol edip \"Tekrar dene\"ye bas.");
    }

    private static boolean busy(int code) { return code == 503 || code == 500 || code == 502 || code == 504; }

    private Exception friendly(HttpError e) {
        String msg = e.getMessage();
        if (e.code == 400 || e.code == 403) msg = "API anahtarı veya model adı hatalı olabilir.\n" + msg;
        if (e.code == 429) msg = "Günlük/dakikalık kullanım sınırı doldu, biraz bekleyip tekrar dene.\n" + msg;
        return new Exception("Hata " + e.code + ": " + msg);
    }

    private String suggestion(String resp) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("models/([A-Za-z0-9._-]+)").matcher(resp);
        String s = null;
        while (m.find()) if (!m.group(1).equals(model)) s = m.group(1).replaceAll("[.]+$", "");
        if (s == null && !model.equals(Store.DEFAULT_MODEL)) s = Store.DEFAULT_MODEL;
        return s;
    }

    /** Yedek modeller (en fazla 4): önce günlük ücretsiz sınırı geniş olan "lite" modeller, sonra diğer flash modeller. */
    private List<String> fallbacks() {
        List<String> all = new ArrayList<>();
        all.add(Store.DEFAULT_MODEL);
        try {
            if (modelCache == null) {
                List<String> found = listModels();
                if (!found.isEmpty()) modelCache = found;
            }
            if (modelCache != null) {
                for (String m : modelCache) if (m.contains("lite")) all.add(m);
                for (String m : modelCache) if (!m.contains("lite")) all.add(m);
            }
        } catch (Exception ignored) { }
        List<String> out = new ArrayList<>();
        for (String m : all)
            if (out.size() < 4 && !m.equals(model) && !out.contains(m) && !isUsedUp(m)) out.add(m);
        return out;
    }

    private List<String> listModels() throws Exception {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("x-goog-api-key", key);
        int code = c.getResponseCode();
        String resp = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        List<String> out = new ArrayList<>();
        if (code >= 400) return out;
        JSONArray arr = new JSONObject(resp).optJSONArray("models");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m == null) continue;
            String name = m.optString("name").replace("models/", "");
            JSONArray methods = m.optJSONArray("supportedGenerationMethods");
            boolean gen = methods != null && methods.toString().contains("generateContent");
            String low = name.toLowerCase();
            if (!gen || !low.contains("flash")) continue;
            if (low.contains("tts") || low.contains("image") || low.contains("audio") || low.contains("live")
                    || low.contains("embed") || low.contains("thinking")
                    || low.contains("omni") || low.endsWith("-latest") || low.startsWith("gemini-1")
                    || low.startsWith("gemini-2")) continue;
            out.add(name);
        }
        // Yeni sürümler önce (isim sırası tersten)
        java.util.Collections.sort(out, java.util.Collections.reverseOrder());
        return out;
    }

    private String call(String useModel, String system, JSONArray contents, boolean json, double temperature) throws Exception {
        JSONObject body = new JSONObject();
        body.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", system))));
        body.put("contents", contents);
        // Gemini 3.x modelleri temperature ayarını artık kabul etmiyor; sadece eski modellerde gönder
        JSONObject cfg = new JSONObject();
        if (useModel.startsWith("gemini-1") || useModel.startsWith("gemini-2")) cfg.put("temperature", temperature);
        if (json) cfg.put("responseMimeType", "application/json");
        body.put("generationConfig", cfg);

        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                + URLEncoder.encode(useModel, "UTF-8") + ":generateContent");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(150000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("x-goog-api-key", key);
        try (OutputStream o = c.getOutputStream()) {
            o.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        String resp = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) {
            String msg = resp;
            try { msg = new JSONObject(resp).getJSONObject("error").optString("message", resp); }
            catch (Exception ignored) { }
            throw new HttpError(code, resp, msg);
        }
        JSONObject r = new JSONObject(resp);
        JSONArray cands = r.optJSONArray("candidates");
        JSONObject content = cands != null && cands.length() > 0 ? cands.getJSONObject(0).optJSONObject("content") : null;
        JSONArray parts = content != null ? content.optJSONArray("parts") : null;
        if (parts == null) throw new Exception("Yapay zekâ boş cevap verdi. \"Tekrar dene\"ye bas.");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (part.optBoolean("thought", false)) continue;
            sb.append(part.optString("text", ""));
        }
        return sb.toString().trim();
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }

    public static JSONObject msg(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }
}
