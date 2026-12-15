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

/** Google Gemini API ile konuşur. Arka planda (ana iş parçacığı dışında) çağrılmalı. */
public class Gemini {
    private final String key;
    private String model;
    private Store store;
    private boolean switched = false;

    public Gemini(String key, String model) {
        this.key = key;
        this.model = model;
    }

    /** Ayarlardaki anahtar ve modelle; Google bir model kapatıp yenisini önerirse ona geçer ve kaydeder. */
    public Gemini(Store store) {
        this(store.apiKey(), store.model());
        this.store = store;
    }

    /**
     * @param system   sistem talimatı
     * @param contents [{role:"user"|"model", parts:[{text}]}]
     * @param json     cevap JSON olarak mı istensin
     */
    public String generate(String system, JSONArray contents, boolean json, double temperature) throws Exception {
        JSONObject body = new JSONObject();
        body.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", system))));
        body.put("contents", contents);
        // Gemini 3.x modelleri temperature ayarını artık kabul etmiyor; sadece eski modellerde gönder
        JSONObject cfg = new JSONObject();
        if (model.startsWith("gemini-1") || model.startsWith("gemini-2")) cfg.put("temperature", temperature);
        if (json) cfg.put("responseMimeType", "application/json");
        body.put("generationConfig", cfg);

        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                + URLEncoder.encode(model, "UTF-8") + ":generateContent");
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
        if (code == 404 && !switched) {
            // "...use models/<yeni-model>..." önerisi varsa bir kez o modelle tekrar dene
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("models/([A-Za-z0-9._-]+)").matcher(resp);
            String suggestion = null;
            while (m.find()) if (!m.group(1).equals(model)) suggestion = m.group(1).replaceAll("[.]+$", "");
            if (suggestion == null && !model.equals(Store.DEFAULT_MODEL)) suggestion = Store.DEFAULT_MODEL;
            if (suggestion != null) {
                switched = true;
                model = suggestion;
                if (store != null) store.setModel(suggestion);
                return generate(system, contents, json, temperature);
            }
        }
        if (code >= 400) {
            String msg = resp;
            try { msg = new JSONObject(resp).getJSONObject("error").optString("message", resp); }
            catch (Exception ignored) { }
            if (code == 400 || code == 403) msg = "API anahtarı veya model adı hatalı olabilir.\n" + msg;
            if (code == 429) msg = "Kullanım sınırı doldu, biraz bekleyip tekrar dene.\n" + msg;
            throw new Exception("Hata " + code + ": " + msg);
        }
        JSONObject r = new JSONObject(resp);
        JSONArray parts = r.getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts");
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
