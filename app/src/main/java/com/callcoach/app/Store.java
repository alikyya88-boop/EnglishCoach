package com.callcoach.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/** Ayarlar, kalıp defteri ve görüşme geçmişi (telefonda saklanır). */
public class Store {
    private final SharedPreferences p;

    public Store(Context c) {
        p = c.getSharedPreferences("callcoach", Context.MODE_PRIVATE);
    }

    public String apiKey() { return p.getString("apiKey", "").trim(); }
    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";

    public String model() {
        String m = p.getString("model", "").trim();
        // Kapatılan eski modeller (2.x) otomatik olarak yenisine geçer
        if (m.isEmpty() || m.startsWith("gemini-2") || m.startsWith("gemini-1")) return DEFAULT_MODEL;
        return m;
    }

    public void setModel(String m) { p.edit().putString("model", m).apply(); }

    // ---- Azure telaffuz ölçümü (isteğe bağlı) ----
    public String azureKey() { return p.getString("azKey", "").trim(); }
    public String azureRegion() { String r = p.getString("azRegion", "").trim(); return r.isEmpty() ? "westeurope" : r; }
    public boolean hasAzure() { return !azureKey().isEmpty(); }
    public void setAzure(String key, String region) { p.edit().putString("azKey", key.trim()).putString("azRegion", region.trim()).apply(); }

    /** true: konuşma tanımada Google'ın ses penceresi kullanılır (arka plan tanıma çalışmayan telefonlar için). */
    public boolean useVoiceDialog() { return p.getBoolean("voiceDialog2", false); }
    public void setUseVoiceDialog(boolean v) { p.edit().putBoolean("voiceDialog2", v).apply(); }
    public int accent() { return p.getInt("accent", 0); }
    public float speed() { return p.getFloat("speed", 1.0f); }
    public boolean hideText() { return p.getBoolean("hideText", false); }

    public void save(String key, String model, int accent, float speed, boolean hideText) {
        p.edit().putString("apiKey", key).putString("model", model)
                .putInt("accent", accent).putFloat("speed", speed)
                .putBoolean("hideText", hideText).apply();
    }

    public static final String[] ACCENT_NAMES = {
            "Amerikan (US)", "İngiliz (UK)", "Avustralya", "Hint (India)", "Her seferinde karışık"};

    /** Seçilen aksana göre konuşma dili. Karışık modda rastgele. */
    public Locale accentLocale() {
        int a = accent();
        if (a == 4) a = (int) (Math.random() * 4);
        switch (a) {
            case 1: return Locale.UK;
            case 2: return new Locale("en", "AU");
            case 3: return new Locale("en", "IN");
            default: return Locale.US;
        }
    }

    // ---- Kalıp defteri ----
    public JSONArray phrases() {
        try { return new JSONArray(p.getString("phrases", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    public boolean addPhrase(String phrase, String meaning) {
        if (phrase == null || phrase.trim().isEmpty() || phrase.equals("null")) return false;   // yapay zekâ boş alan gönderebiliyor
        JSONArray a = phrases();
        try {
            for (int i = 0; i < a.length(); i++)
                if (a.getJSONObject(i).optString("phrase").equalsIgnoreCase(phrase)) return false;
            a.put(new JSONObject().put("phrase", phrase).put("meaning", meaning));
        } catch (Exception e) { return false; }
        p.edit().putString("phrases", a.toString()).apply();
        return true;
    }

    public void removePhrase(int index) {
        JSONArray a = phrases();
        a.remove(index);
        p.edit().putString("phrases", a.toString()).apply();
    }

    // ---- Günlük program (hafta içi 40 dk) ----
    public static final String SPEAK = "speak", READ = "read", LISTEN = "listen";

    // Konuşmanın iki bölümü: Shadowing 7 dk, Sohbet koçu 13 dk
    public static final String S_REPEAT = "s_shadow", S_INTERVIEW = "s_chat";

    public static int goalSeconds(String part) {
        switch (part) {
            case SPEAK: return 20 * 60;
            case S_REPEAT: return 7 * 60;
            case S_INTERVIEW: return 13 * 60;
            default: return 10 * 60;   // okuma, dinleme
        }
    }

    public static String dateKey(java.util.Calendar c) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
    }

    public static String today() { return dateKey(java.util.Calendar.getInstance()); }

    public int seconds(String date, String part) { return p.getInt("t_" + date + "_" + part, 0); }

    public void addSeconds(String part, int secs) {
        if (secs <= 0) return;
        String k = "t_" + today() + "_" + part;
        p.edit().putInt(k, p.getInt(k, 0) + secs).apply();
    }

    public boolean partDone(String date, String part) { return seconds(date, part) >= goalSeconds(part); }

    public boolean dayDone(String date) {
        return partDone(date, SPEAK) && partDone(date, READ) && partDone(date, LISTEN);
    }

    public static boolean weekend(java.util.Calendar c) {
        int d = c.get(java.util.Calendar.DAY_OF_WEEK);
        return d == java.util.Calendar.SATURDAY || d == java.util.Calendar.SUNDAY;
    }

    /** Arka arkaya tamamlanan hafta içi gün sayısı (hafta sonu seriyi bozmaz). */
    public int streak() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        if (!dayDone(dateKey(c))) c.add(java.util.Calendar.DAY_OF_MONTH, -1);
        int n = 0;
        for (int i = 0; i < 400; i++) {
            if (!weekend(c)) {
                if (dayDone(dateKey(c))) n++; else break;
            }
            c.add(java.util.Calendar.DAY_OF_MONTH, -1);
        }
        return n;
    }

    // Günün okuma/dinleme metni bir kez üretilir, tekrar açınca aynısı gelir
    public String cache(String key) { return p.getString("c_" + key, null); }
    public void putCache(String key, String value) {
        SharedPreferences.Editor e = p.edit();
        for (String k : p.getAll().keySet())          // eski günlerin metinlerini sil
            if (k.startsWith("c_") && !k.contains(today())) e.remove(k);
        e.putString("c_" + key, value).apply();
    }

    // Yedek metin: yeni metin alınamazsa (kota dolu, internet yok) kullanılmak üzere saklanan, hiç açılmamış metin
    public boolean hasSpare(String mode) { return p.contains("spare_" + mode); }
    public void putSpare(String mode, String value) { p.edit().putString("spare_" + mode, value).apply(); }
    public String takeSpare(String mode) {
        String v = p.getString("spare_" + mode, null);
        if (v != null) p.edit().remove("spare_" + mode).apply();
        return v;
    }

    // ---- Daha önce çıkan içerik (tekrarı önlemek için; en yenisi sonda) ----
    public static final String R_SENTENCE = "shSent", R_SITUATION = "shSit", R_TOPIC = "chTopic", R_QUESTION = "chQuest", R_ANSWER = "chAnswer";

    public java.util.List<String> recent(String kind) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("recent_" + kind, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        return out;
    }

    public void addRecent(String kind, java.util.List<String> items, int max) {
        java.util.List<String> all = recent(kind);
        for (String s : items) if (s != null && !s.trim().isEmpty()) all.add(s.trim());
        if (all.size() > max) all = all.subList(all.size() - max, all.size());
        p.edit().putString("recent_" + kind, new JSONArray(all).toString()).apply();
    }

    public void addRecent(String kind, String item, int max) { addRecent(kind, java.util.Collections.singletonList(item), max); }

    /** Bugünkü Shadowing setinde nerede kalındı (ekrandan çıkıp girince devam etmek için). */
    public String shadowState() { return p.getString("shadowState", ""); }
    public void setShadowState(String s) { p.edit().putString("shadowState", s).apply(); }

    /** Set türünün sırası; her yeni sette bir artar. */
    public int nextShadowForm() {
        int n = p.getInt("shadowForm", 0);
        p.edit().putInt("shadowForm", n + 1).apply();
        return n;
    }

    // ---- Konuşma seviyeleri (1–5) ve konuşma hızı ----
    public int shadowLevel() { return p.getInt("shadowLevel", 1); }
    public int chatLevel() { return p.getInt("chatLevel", 1); }
    public void setShadowLevel(int l) { p.edit().putInt("shadowLevel", Math.max(1, Math.min(5, l))).apply(); }
    public void setChatLevel(int l) { p.edit().putInt("chatLevel", Math.max(1, Math.min(5, l))).apply(); }

    /** Bir sohbet oturumunun ortalama konuşma hızı (kelime/dakika). Son 30 oturum tutulur. */
    public void addWpm(int wpm) {
        String s = p.getString("wpm", "");
        s = s.isEmpty() ? String.valueOf(wpm) : s + "," + wpm;
        if (s.split(",").length > 30) s = s.substring(s.indexOf(',') + 1);
        p.edit().putString("wpm", s).apply();
    }

    public String wpmTrend() {
        String s = p.getString("wpm", "");
        if (s.isEmpty()) return "henüz yok";
        String[] a = s.split(",");
        int first = Integer.parseInt(a[0]), last = Integer.parseInt(a[a.length - 1]);
        return a.length == 1 ? last + " kelime/dk" : last + " kelime/dk (ilk: " + first + ")";
    }

    public String progressText() {
        return "🔥 Seri: " + streak() + " gün\n"
                + "🗣 Shadowing seviyesi: " + shadowLevel() + "/5   •   Sohbet seviyesi: " + chatLevel() + "/5\n"
                + "⏩ Konuşma hızın: " + wpmTrend();
    }
}
