package com.callcoach.app;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Microsoft Azure AI Speech — Pronunciation Assessment (REST, kısa ses ≤ 30 sn).
 * Ham sesi 16 kHz mono 16-bit PCM olarak kaydeder, referans cümleyle birlikte gönderir.
 */
public class Azure {

    // ============================================================ Değerlendirme isteği

    /** NBest[0] döner (Words, Phonemes ve PronunciationAssessment puanlarıyla). Arka planda çağır. */
    public static JSONObject assess(String key, String region, byte[] pcm, String reference) throws Exception {
        JSONObject cfg = new JSONObject()
                .put("ReferenceText", reference)
                .put("GradingSystem", "HundredMark")
                .put("Granularity", "Phoneme")
                .put("Dimension", "Comprehensive")
                .put("PhonemeAlphabet", "IPA")
                .put("EnableMiscue", true)
                .put("EnableProsodyAssessment", true);
        String header = Base64.encodeToString(cfg.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);

        URL url = new URL("https://" + URLEncoder.encode(region.trim().toLowerCase(), "UTF-8")
                + ".stt.speech.microsoft.com/speech/recognition/conversation/cognitiveservices/v1?language=en-US&format=detailed");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(45000);
        c.setDoOutput(true);
        c.setRequestProperty("Ocp-Apim-Subscription-Key", key.trim());
        c.setRequestProperty("Content-Type", "audio/wav; codecs=audio/pcm; samplerate=16000");
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Pronunciation-Assessment", header);
        byte[] wav = wav(pcm);
        c.setFixedLengthStreamingMode(wav.length);
        try (OutputStream o = c.getOutputStream()) { o.write(wav); }

        int code = c.getResponseCode();
        String resp = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code == 401 || code == 403) throw new Exception("Azure anahtarı veya bölgesi hatalı (Ayarlar'ı kontrol et).");
        if (code == 429) throw new Exception("Azure kullanım sınırı doldu, biraz bekleyip tekrar dene.");
        if (code >= 400) throw new Exception("Azure hatası " + code + ": " + resp);

        JSONObject r = new JSONObject(resp);
        String st = r.optString("RecognitionStatus");
        if (!"Success".equals(st)) {
            if ("NoMatch".equals(st) || "InitialSilenceTimeout".equals(st)) return null;   // konuşma duyulmadı
            throw new Exception("Azure: " + st);
        }
        JSONArray nb = r.optJSONArray("NBest");
        return nb == null || nb.length() == 0 ? null : nb.getJSONObject(0);
    }

    /** Puan nesnesi: yeni biçimde "PronunciationAssessment" içinde, eski biçimde doğrudan nesnede. */
    public static JSONObject scores(JSONObject o) {
        JSONObject pa = o.optJSONObject("PronunciationAssessment");
        return pa != null ? pa : o;
    }

    // ============================================================ Ses kaydı

    public interface Listener {
        void onSpeechStart();
        void onDone(byte[] pcm, boolean heardSpeech);
    }

    /** 16 kHz mono PCM kaydedici: konuşma başlayıp 1.3 sn sessizlik olunca ya da süre dolunca kendiliğinden durur. */
    public static class Recorder {
        static final int RATE = 16000;
        private volatile boolean running = false;
        private Thread thread;

        public void start(int maxSec, Listener l, android.os.Handler ui) {
            running = true;
            thread = new Thread(() -> {
                int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int chunk = RATE / 10;                      // 100 ms = 1600 örnek
                AudioRecord ar = null;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                boolean speech = false;
                try {
                    ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, chunk * 2 * 4));
                    ar.startRecording();
                    short[] buf = new short[chunk];
                    byte[] bytes = new byte[chunk * 2];
                    long startMs = System.currentTimeMillis();
                    int silentChunks = 0, loudChunks = 0;
                    double noise = 300;                       // ortam gürültüsü tahmini
                    while (running) {
                        int n = ar.read(buf, 0, chunk);
                        if (n <= 0) continue;
                        double sum = 0;
                        for (int i = 0; i < n; i++) {
                            sum += buf[i] * (double) buf[i];
                            bytes[i * 2] = (byte) (buf[i] & 0xff);
                            bytes[i * 2 + 1] = (byte) ((buf[i] >> 8) & 0xff);
                        }
                        out.write(bytes, 0, n * 2);
                        double rms = Math.sqrt(sum / n);
                        long el = System.currentTimeMillis() - startMs;
                        if (!speech && el < 600) noise = Math.max(150, (noise + rms) / 2);   // ilk anlar: gürültüyü öğren
                        boolean loud = rms > Math.max(600, noise * 3);
                        if (loud) { loudChunks++; silentChunks = 0; } else silentChunks++;
                        if (!speech && loudChunks >= 2) {
                            speech = true;
                            ui.post(l::onSpeechStart);
                        }
                        if (speech && silentChunks >= 13) break;          // 1.3 sn sessizlik
                        if (!speech && el > 8000) break;                   // 8 sn hiç konuşma yok
                        if (el > maxSec * 1000L) break;
                    }
                } catch (Exception ignored) {
                } finally {
                    if (ar != null) { try { ar.stop(); } catch (Exception ignored) { } ar.release(); }
                }
                running = false;
                final byte[] pcm = out.toByteArray();
                final boolean heard = speech;
                ui.post(() -> l.onDone(pcm, heard));
            });
            thread.start();
        }

        /** Kullanıcı ⏹'e bastı: kaydı bitir (onDone yine çağrılır). */
        public void stop() { running = false; }

        public boolean isRunning() { return running; }
    }

    // ============================================================ Yardımcılar

    static byte[] wav(byte[] pcm) {
        int rate = Recorder.RATE, ch = 1, bits = 16;
        int byteRate = rate * ch * bits / 8;
        ByteArrayOutputStream b = new ByteArrayOutputStream(44 + pcm.length);
        writeStr(b, "RIFF"); writeInt(b, 36 + pcm.length); writeStr(b, "WAVE");
        writeStr(b, "fmt "); writeInt(b, 16); writeShort(b, 1); writeShort(b, ch);
        writeInt(b, rate); writeInt(b, byteRate); writeShort(b, ch * bits / 8); writeShort(b, bits);
        writeStr(b, "data"); writeInt(b, pcm.length);
        b.write(pcm, 0, pcm.length);
        return b.toByteArray();
    }

    private static void writeStr(ByteArrayOutputStream b, String s) { byte[] x = s.getBytes(StandardCharsets.US_ASCII); b.write(x, 0, x.length); }
    private static void writeInt(ByteArrayOutputStream b, int v) { b.write(v); b.write(v >> 8); b.write(v >> 16); b.write(v >> 24); }
    private static void writeShort(ByteArrayOutputStream b, int v) { b.write(v); b.write(v >> 8); }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }
}
