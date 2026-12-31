package com.callcoach.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Günlük 20 dk konuşma koçu, iki bölüm:
 * 0) Shadowing — 7 dk: doğal cümleyi dinle, aynı ritimle tekrar et. Seviye 1–5 kendiliğinden ayarlanır.
 * 1) Sohbet koçu — 13 dk: yapay zekâ ile gerçek sohbet. Her cevapta en fazla 1 düzeltme,
 *    düzeltilmiş cümleyi sesli tekrar, takılınca Türkçe yardım, konuşma hızı ölçümü, seviye 1–5.
 */
public class SpeakActivity extends Activity {

    static final String[] STAGE_NAMES = {"🔁 Shadowing", "💬 Sohbet"};
    static final String[] STAGE_PARTS = {Store.S_REPEAT, Store.S_INTERVIEW};

    // Shadowing seviyeleri
    static final String[] SHADOW_LEVEL = {
            "very common everyday sentences of 5-8 words, simple grammar",
            "everyday sentences of 8-11 words with common phrasal verbs",
            "natural sentences of 10-14 words with phrasal verbs and fixed expressions people use when giving opinions or telling stories",
            "longer natural sentences of 13-18 words with idioms, linking words and some academic vocabulary",
            "fast, native-like sentences of 16-24 words with idioms, complex clauses and connected speech",
    };
    static final float[] SHADOW_RATE = {0.8f, 0.88f, 0.95f, 1.0f, 1.08f};

    // Sohbet seviyeleri
    static final String[] CHAT_LEVEL = {
            "Level 1: very easy. Ask simple personal questions (daily routine, food, hobbies, weekend). Speak slowly with short, simple sentences. Never disagree.",
            "Level 2: easy. Talk about experiences and plans (travel, work, childhood, goals). Simple sentences; ask for a little more detail.",
            "Level 3: medium. Ask for opinions on everyday issues and reasons for them. Normal speed; sometimes ask 'why?' or for an example.",
            "Level 4: upper. Discuss social and abstract topics (education, technology and society, cities, work culture). Ask them to compare, explain causes and effects; occasionally offer a different view.",
            "Level 5: advanced. Debate: take the opposite side politely, challenge their arguments, ask hypothetical questions, use idioms and natural fast speech.",
    };

    private Store store;
    private Gemini ai;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SpeechRecognizer rec;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int stage = 0;
    private final Button[] tabs = new Button[2];
    private LinearLayout body, controls;
    private LinearLayout target;     // içeriğin eklendiği yer (sohbette kalıcı sohbet kutusu)
    private LinearLayout chatBox;
    private ScrollView scroll;
    private TextView timer, status;
    private long since = 0;
    private long lastTouch = System.currentTimeMillis();
    private final boolean[] doneToast = new boolean[2];
    private Runnable afterSpeak;
    private boolean interrupted = false;
    private boolean resumed = false;   // ekran açık mı (arka plandayken ses çalma)

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        ai = new Gemini(store);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int p = Ui.dp(this, 14);
        root.setPadding(p, p * 2, p, p);

        root.addView(Ui.text(this, "🗣 Konuşma — 20 dk", 22, Ui.TEXT, true));
        timer = Ui.text(this, "", 14, Ui.ACCENT, true);
        root.addView(timer, Ui.matchWrap(this, 2));

        LinearLayout tabRow = Ui.row(this);
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            tabs[i] = Ui.button(this, STAGE_NAMES[i], Ui.CARD);
            tabs[i].setTextSize(15);
            tabs[i].setOnClickListener(v -> switchStage(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) lp.leftMargin = Ui.dp(this, 6);
            tabRow.addView(tabs[i], lp);
        }
        root.addView(tabRow, Ui.matchWrap(this, 10));

        scroll = new ScrollView(this);
        body = Ui.column(this);
        body.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        status = Ui.text(this, "", 15, Ui.AMBER, true);
        status.setGravity(Gravity.CENTER);
        root.addView(status, Ui.matchWrap(this, 4));
        controls = Ui.column(this);
        root.addView(controls, Ui.matchWrap(this, 4));
        setContentView(root);

        tts = new TextToSpeech(this, st -> {
            if (st != TextToSpeech.SUCCESS) { toast("Telefonda İngilizce ses motoru yok."); return; }
            int r = tts.setLanguage(store.accentLocale());
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.US);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { ui.post(() -> spoken(id)); }
                @Override public void onError(String id) { ui.post(() -> spoken(id)); }
            });
            ttsReady = true;
        });

        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);

        restoreShadow();
        stage = store.partDone(Store.today(), STAGE_PARTS[0]) ? 1 : 0;
        paintTabs();
        renderStage();
    }

    // ================================================================ Süre

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            int run = (int) ((System.currentTimeMillis() - since) / 1000);
            String part = STAGE_PARTS[stage];
            int sec = store.seconds(Store.today(), part) + run;
            int goal = Store.goalSeconds(part);
            int total = store.seconds(Store.today(), Store.SPEAK) + run;
            String st = sec >= goal ? "✅ tamam"
                    : String.format(Locale.US, "%d:%02d / %d:00", sec / 60, sec % 60, goal / 60);
            timer.setText(STAGE_NAMES[stage] + ": " + st + "     •     Toplam: " + Math.min(20, total / 60) + "/20 dk");
            if (sec >= goal && !doneToast[stage]) {
                doneToast[stage] = true;
                toast(stage == 0 ? "Shadowing süresi doldu 👍 Sıradaki: Sohbet" : "Sohbet süresi doldu 👍 İstersen \"Bitir ve değerlendir\"e bas.");
            }
            if (recActive) {
                int left = (int) Math.max(0, (recEnd - System.currentTimeMillis()) / 1000);
                status.setText("⏺ Dinliyorum… (" + left + " sn)   •   bitince ⏹'e bas");
            }
            Ui.keepScreenOn(SpeakActivity.this, recActive || azRec != null || tts.isSpeaking(), lastTouch);
            ui.postDelayed(this, 1000);
        }
    };

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        lastTouch = System.currentTimeMillis();
    }

    private void flush() {
        long now = System.currentTimeMillis();
        int secs = (int) ((now - since) / 1000);
        store.addSeconds(STAGE_PARTS[stage], secs);
        store.addSeconds(Store.SPEAK, secs);
        since = now;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        since = System.currentTimeMillis();
        for (int i = 0; i < 2; i++) doneToast[i] = store.partDone(Store.today(), STAGE_PARTS[i]);
        if (interrupted) { interrupted = false; renderStage(); }
        ui.post(tick);
    }

    @Override protected void onPause() {
        resumed = false;
        flush();
        saveShadow();
        ui.removeCallbacks(tick);
        if (dialogPending) { super.onPause(); return; }   // Google ses penceresi açık: kaydı bozma
        if (recActive || afterSpeak != null || azRec != null) interrupted = true;
        cancelAll();
        super.onPause();
    }

    private void switchStage(int s) {
        if (s == stage) return;
        cancelAll();
        flush();
        stage = s;
        paintTabs();
        renderStage();
    }

    private void paintTabs() {
        for (int i = 0; i < 2; i++)
            tabs[i].setBackground(Ui.round(i == stage ? Ui.ACCENT : Ui.CARD, Ui.dp(this, 12)));
    }

    private void renderStage() {
        body.removeAllViews();
        controls.removeAllViews();
        target = body;
        status.setText("");
        if (stage == 0) renderShadow();
        else {
            renderChat();
            List<Runnable> late = new ArrayList<>(lateChat);   // başka sekmedeyken gelen cevaplar
            lateChat.clear();
            for (Runnable r : late) r.run();
        }
    }

    // ================================================================ Ses: konuşma (TTS)

    private void speak(String text, float rate, Runnable then) {
        if (!ttsReady) { toast("Ses motoru hazırlanıyor, bir saniye sonra tekrar dene."); return; }
        if (!resumed) return;   // uygulama arka plandayken konuşma (geri dönünce 🔊 ile dinlenebilir)
        if (recActive) cancelRecording();
        afterSpeak = then;
        tts.setSpeechRate(store.speed() * rate);
        status.setText("🔊 Dinle…");
        speakId = "s" + (++speakNo);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, speakId);
    }

    private int speakNo = 0;
    private String speakId = "";

    private void spoken(String id) {
        if (!id.equals(speakId)) return;   // önceki sesin geç gelen bitiş haberi
        Runnable r = afterSpeak;
        afterSpeak = null;
        if (status.getText().toString().startsWith("🔊")) status.setText("");
        if (r != null && !isFinishing()) r.run();
    }

    // ================================================================ Ses: kayıt

    interface Done { void on(String text, int seconds); }

    private boolean recActive = false, recStopping = false;
    private long recEnd = 0, recStart = 0;
    private int recToken = 0;   // her kayıtta artar; eski kaydın gecikmiş başlatması yenisine karışmasın
    private String recLang = "en-US";
    private StringBuilder recBuf;
    private Done recDone;
    private TextView recLive;

    private boolean heard = false, dialogPending = false;
    private String lastPartial = "";
    private boolean recSingle = false;  // kısa serbest kayıtlar (Türkçe yardım): ilk cümleden sonra bitir
    private String recRef = null;       // tekrar edilen cümle: duraklamada bitirme, cümle tamamlanana kadar dinle
    private static final long QUIET_MS = 4000, NOTHING_HEARD_MS = 20000;
    private int lastError = 0, failCount = 0;

    private final Runnable recTimeout = this::requestStop;
    private final Runnable recSafety = this::deliver;
    /** Cümle tekrarında uzun süre yeni kelime duyulmadı: eldekiyle bitir. */
    private final Runnable recQuiet = () -> {
        if (!recActive) return;
        if (rec != null) try { rec.cancel(); } catch (Exception ignored) { }
        deliver();
    };

    /** maxSec saniye dinler; sessizlikte kesilirse kendini yeniden başlatır (uzun cevaplar için). */
    private void record(int maxSec, String lang, TextView live, Done done) { record(maxSec, lang, live, done, null); }

    /** Verilen cümlenin tekrarını dinler: duraklamalar kaydı bitirmez, parçalar birleştirilir. */
    private void recordSentence(String sentence, TextView live, Done done, String hint) {
        nextRef = sentence;
        record(20 + 2 * words(sentence).size(), "en-US", live, done, hint);
        nextRef = null;
    }

    private String nextRef = null;

    /** hint: Google ses penceresi açıkken üstte gösterilecek metin (pencere ekrandaki yazıyı kapattığı için). */
    private void record(int maxSec, String lang, TextView live, Done done, String hint) {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            toast("Önce mikrofon iznini ver, sonra tekrar dene.");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Telefonunda ses tanıma yok. Google uygulamasını güncelle.");
            return;
        }
        if (recActive || azRec != null) cancelRecording();   // kayıt sürerken başka bir 🎤'ye basıldı
        if (tts != null) tts.stop();
        afterSpeak = null;

        // Yedek yol: Google'ın kendi ses penceresi (bazı telefonlarda arka plan tanıma çalışmıyor)
        if (store.useVoiceDialog()) {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "tr-TR".equals(lang) ? "Türkçe konuş" : "Speak now");
            recDone = done;
            recLive = live;
            recStart = System.currentTimeMillis();
            try {
                dialogPending = true;
                startActivityForResult(i, 77);
                if (hint != null && !hint.isEmpty()) showHint(hint);
                return;
            } catch (Exception e) {
                dialogPending = false;
                store.setUseVoiceDialog(false);
                toast("Google ses penceresi açılamadı, normal yönteme dönüldü.");
            }
        }

        if (rec == null) {
            rec = createRecognizer();
            rec.setRecognitionListener(listener);
        }
        heard = false;
        lastError = 0;
        lastPartial = "";
        recRef = nextRef;
        recSingle = recRef == null && maxSec <= 45;
        recBuf = new StringBuilder();
        recDone = done;
        recLive = live;
        recLang = lang;
        recActive = true;
        recStopping = false;
        recStart = System.currentTimeMillis();
        recEnd = recStart + maxSec * 1000L;
        ui.postDelayed(recTimeout, maxSec * 1000L);
        if (recRef != null) ui.postDelayed(recQuiet, NOTHING_HEARD_MS);
        if (recLive != null) { recLive.setText("⏳ Mikrofon hazırlanıyor…"); recLive.setTextColor(Ui.MUTED); }
        showStopButton(true);
        final int token = ++recToken;
        ui.postDelayed(() -> { if (recActive && token == recToken) startRec(); }, 300);   // hoparlör sesi bitsin
    }

    /** Telefonda varsa Google'ın ses tanıma servisini seç (bazı markaların kendi servisi boş döner). */
    private SpeechRecognizer createRecognizer() {
        try {
            List<android.content.pm.ResolveInfo> list = getPackageManager().queryIntentServices(
                    new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), 0);
            String[] prefer = {"com.google.android.googlequicksearchbox", "com.google.android.tts", "com.google.android.as"};
            for (String pkg : prefer)
                for (android.content.pm.ResolveInfo ri : list)
                    if (ri.serviceInfo != null && pkg.equals(ri.serviceInfo.packageName))
                        return SpeechRecognizer.createSpeechRecognizer(this,
                                new android.content.ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name));
        } catch (Exception ignored) { }
        return SpeechRecognizer.createSpeechRecognizer(this);
    }

    private Toast hintToast;

    /** Metni Google penceresinin üstünde ~10 sn göster (Toast pencerelerin üstünde görünür). */
    private void showHint(String text) {
        final String msg = "🗣 " + text;
        for (int k = 0; k < 3; k++) {
            ui.postDelayed(() -> {
                if (!dialogPending) return;
                if (hintToast != null) hintToast.cancel();
                hintToast = Toast.makeText(this, msg, Toast.LENGTH_LONG);
                hintToast.setGravity(android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL, 0, Ui.dp(this, 70));
                hintToast.show();
            }, k * 3400L);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != 77) return;
        dialogPending = false;
        if (hintToast != null) hintToast.cancel();
        String text = "";
        if (resultCode == RESULT_OK && data != null) {
            ArrayList<String> m = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (m != null && !m.isEmpty()) text = m.get(0).trim();
        }
        if (recLive != null) recLive.setText(text);
        int secs = (int) Math.max(1, (System.currentTimeMillis() - recStart) / 1000);
        Done d = recDone;
        recDone = null;
        if (d != null) d.on(text, secs);
    }

    private void startRec() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, recLang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
        try { rec.startListening(i); } catch (Exception e) { deliver(); }
    }

    private void requestStop() {
        if (azRec != null) { azRec.stop(); return; }
        if (!recActive || recStopping) return;
        recStopping = true;
        try { rec.stopListening(); } catch (Exception ignored) { }
        ui.postDelayed(recSafety, 2500);
    }

    private void deliver() {
        if (!recActive) return;
        recActive = false;
        recStopping = false;
        ui.removeCallbacks(recTimeout);
        ui.removeCallbacks(recSafety);
        ui.removeCallbacks(recQuiet);
        status.setText("");
        showStopButton(false);
        int secs = (int) Math.max(1, (System.currentTimeMillis() - recStart) / 1000);
        flushPartial();
        String text = recBuf.toString().trim();
        if (text.isEmpty() && !heard) {
            failCount++;
            // Otomatik olarak Google penceresine GEÇME (pencere cümleyi kapatıyor); sadece uyar
            toast("Ses algılanmadı" + (lastError != 0 ? " (kod " + lastError + ")" : "") + ". Yeşil \"Şimdi konuş!\" yazısını görünce konuş.");
        } else if (!text.isEmpty()) failCount = 0;
        Done d = recDone;
        recDone = null;
        if (d != null) d.on(text, secs);
    }

    private void cancelRecording() {
        if (azRec != null) { azToken++; azRec.stop(); azRec = null; }
        recActive = false;
        recStopping = false;
        recDone = null;
        ui.removeCallbacks(recTimeout);
        ui.removeCallbacks(recSafety);
        ui.removeCallbacks(recQuiet);
        showStopButton(false);
        if (rec != null) try { rec.cancel(); } catch (Exception ignored) { }
    }

    private void cancelAll() {
        cancelRecording();
        afterSpeak = null;
        if (tts != null) tts.stop();
        status.setText("");
    }

    private Button stopBtn;

    /** Kayıt sırasında alttaki düğmelerin yerine büyük bir ⏹ düğmesi göster. */
    private TextView liveBig;   // konuşurken söylenenler: alttaki sabit alanda büyük ve net

    private void showStopButton(boolean on) {
        if (stopBtn == null) {
            stopBtn = Ui.button(this, "⏹ Bitirdim", Ui.RED);
            stopBtn.setTextSize(18);
            stopBtn.setOnClickListener(v -> requestStop());
        }
        if (liveBig == null) {
            liveBig = Ui.text(this, "", 21, Ui.TEXT, true);
            liveBig.setBackground(Ui.round(0xFF1E3A8A, Ui.dp(this, 14)));
            int p = Ui.dp(this, 14);
            liveBig.setPadding(p, p, p, p);
            liveBig.setMaxLines(5);
            liveBig.setEllipsize(android.text.TextUtils.TruncateAt.START);   // uzunsa sonu görünsün
        }
        for (int i = 0; i < controls.getChildCount(); i++) {
            View c = controls.getChildAt(i);
            if (c != stopBtn && c != liveBig) c.setVisibility(on ? View.GONE : View.VISIBLE);
        }
        if (on) {
            liveBig.setText("🎤 …");
            if (liveBig.getParent() == null) controls.addView(liveBig, 0, Ui.matchWrap(this, 4));
            if (stopBtn.getParent() == null) controls.addView(stopBtn, Ui.matchWrap(this, 6));
        } else {
            if (liveBig.getParent() != null) ((LinearLayout) liveBig.getParent()).removeView(liveBig);
            if (stopBtn.getParent() != null) ((LinearLayout) stopBtn.getParent()).removeView(stopBtn);
        }
    }

    private void setLive(String t) {
        if (liveBig != null && liveBig.getParent() != null) liveBig.setText(t.isEmpty() ? "🎤 …" : t);
    }

    private void flushPartial() {
        if (lastPartial == null || lastPartial.isEmpty() || recBuf == null) return;
        recBuf.append(recBuf.length() > 0 ? " " : "").append(lastPartial);
        lastPartial = "";
    }

    /** Cümle tekrarında bir parça bitti (duraklama). Cümle tamamlandıysa true; değilse devamı için sessizlik sayacını kurar. */
    private boolean sentenceDone() {
        if (recRef == null || recBuf.length() == 0) return false;
        if (saidToTheEnd(recRef, recBuf.toString())) return true;
        setLive(recBuf + " …");
        return false;
    }

    /** Cümlenin son kelimesi ve kelimelerin en az %70'i söylendi mi? */
    static boolean saidToTheEnd(String sentence, String said) {
        List<String> ref = words(sentence);
        if (ref.isEmpty()) return true;
        boolean[] hit = matchWords(ref, words(said));
        int ok = 0;
        for (boolean h : hit) if (h) ok++;
        return hit[hit.length - 1] && ok >= 0.7 * hit.length;
    }

    private void restartQuiet() {
        if (recRef == null) return;
        ui.removeCallbacks(recQuiet);
        ui.postDelayed(recQuiet, QUIET_MS);
    }

    private boolean timeLeft() { return System.currentTimeMillis() < recEnd - 1000; }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) {
            if (recActive && recBuf.length() == 0) setLive("🎤 Şimdi konuş!");
            if (recActive && recLive != null && recBuf.length() == 0) { recLive.setText("🎤 Şimdi konuş!"); recLive.setTextColor(Ui.GREEN); }
        }
        @Override public void onBeginningOfSpeech() { heard = true; }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int eventType, Bundle params) { }

        @Override public void onPartialResults(Bundle r) {
            if (!recActive || recLive == null) return;
            ArrayList<String> m = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            String part = (m != null && !m.isEmpty() && m.get(0) != null) ? m.get(0).trim() : "";
            if (!part.isEmpty()) {
                if (!part.equals(lastPartial)) restartQuiet();   // yeni kelime duyuldu
                heard = true; lastPartial = part;
            }
            recLive.setText((recBuf + " " + part).trim());
            setLive((recBuf + " " + part).trim());
            recLive.setTextColor(Ui.TEXT);
        }

        @Override public void onResults(Bundle r) {
            if (!recActive) return;
            ArrayList<String> m = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            String best = (m != null && !m.isEmpty() && m.get(0) != null) ? m.get(0).trim() : "";
            if (!best.isEmpty()) { lastPartial = best; heard = true; restartQuiet(); }
            flushPartial();   // kesin sonuç boşsa son ara sonucu kullan
            if (recLive != null) recLive.setText(recBuf.toString());
            setLive(recBuf.toString());
            if (recSingle && recBuf.length() > 0 || sentenceDone()) { deliver(); return; }
            if (!recStopping && timeLeft()) startRec(); else deliver();
        }

        @Override public void onError(int error) {
            if (!recActive) return;
            lastError = error;
            flushPartial();   // hata gelse de o ana kadar duyulanı kaybetme
            boolean silent = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
            if (recSingle && recBuf.length() > 0 || sentenceDone()) { deliver(); return; }
            if (!recStopping && timeLeft() && (silent || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) {
                final int token = recToken;
                ui.postDelayed(() -> { if (recActive && !recStopping && token == recToken) startRec(); }, 250);
                return;
            }
            if (!silent && error != SpeechRecognizer.ERROR_CLIENT && recBuf.length() == 0) {
                if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                    toast("Ses tanıma için internet gerekli.");
                else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                    toast("Mikrofon izni gerekli.");
                else toast("Ses tanıma hatası (" + error + ")");
            }
            deliver();
        }
    };

    // ================================================================ Yardımcılar

    private TextView addText(String s, float sp, int color, boolean bold, int topDp) {
        TextView t = Ui.text(this, s, sp, color, bold);
        target.addView(t, Ui.matchWrap(this, topDp));
        return t;
    }

    private Button control(String s, int color) {
        Button b = Ui.button(this, s, color);
        b.setTextSize(17);
        controls.addView(b, Ui.matchWrap(this, 4));
        return b;
    }

    private Button smallBtn(String s) {
        Button b = Ui.button(this, s, Ui.BG);
        b.setTextSize(13);
        b.setTextColor(Ui.ACCENT);
        return b;
    }

    private void scrollDown() { scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN)); }

    private void toast(String m) { ui.post(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show()); }

    private static String clean(String out) {
        out = out.trim();
        if (out.startsWith("```")) out = out.replaceFirst("^```(json)?", "").replaceAll("```\\s*$", "").trim();
        return out;
    }

    interface Got { void on(JSONObject j); }

    /** Sohbet cevabı beklenirken Shadowing sekmesine geçilirse cevap burada bekler, dönünce işlenir. */
    private final List<Runnable> lateChat = new ArrayList<>();

    private void whenOnStage(int s, Runnable r) {
        if (isFinishing() || isDestroyed()) return;
        if (stage == s) r.run();
        else if (s == 1) lateChat.add(r);   // Shadowing cümleleri önbellekten yeniden yüklenir
    }

    /** JSON alanı; yoksa ya da null ise "" (optString null için "null" yazısı döndürür). */
    private static String str(JSONObject j, String key) { return j.isNull(key) ? "" : j.optString(key).trim(); }

    /** Gemini'den JSON al (isteğe bağlı günlük önbellekle). Hata olursa "Tekrar dene" gösterir. */
    private void ask(String cacheKey, String system, JSONArray contents, double temp, Got got, Runnable onFail) {
        String cached = cacheKey == null ? null : store.cache(cacheKey);
        if (cached != null) {
            try { got.on(new JSONObject(cached)); return; } catch (Exception ignored) { }
        }
        final int myStage = stage;
        bg.execute(() -> {
            try {
                JSONObject j = new JSONObject(clean(ai.generate(system, contents, true, temp)));
                if (cacheKey != null) store.putCache(cacheKey, j.toString());
                ui.post(() -> whenOnStage(myStage, () -> got.on(j)));
            } catch (Exception e) {
                final String msg = e instanceof org.json.JSONException
                        ? "Cevap yarım/bozuk geldi. \"Tekrar dene\"ye bas." : e.getMessage();
                ui.post(() -> whenOnStage(myStage, () -> {
                    addText("⚠️ " + msg, 13, Ui.AMBER, false, 8);
                    if (onFail != null) onFail.run();
                    scrollDown();
                }));
            }
        });
    }

    private static JSONArray userMsg(String text) {
        try { return new JSONArray().put(Gemini.msg("user", text)); } catch (Exception e) { return new JSONArray(); }
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        // Tire kelimeyi böler (well-known = well known); kesme işareti yok sayılır (don't = don’t)
        for (String t : s.toLowerCase(Locale.US).split("[\\s\\-‐‑–—]+")) {
            t = t.replaceAll("[^a-z0-9]", "");
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** En uzun ortak alt dizi: asıl cümlenin hangi kelimeleri söylendi? */
    private static boolean[] matchWords(List<String> ref, List<String> hyp) {
        int n = ref.size(), m = hyp.size();
        int[][] d = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--)
            for (int j = m - 1; j >= 0; j--)
                d[i][j] = ref.get(i).equals(hyp.get(j)) ? d[i + 1][j + 1] + 1 : Math.max(d[i + 1][j], d[i][j + 1]);
        boolean[] hit = new boolean[n];
        int i = 0, j = 0;
        while (i < n && j < m) {
            if (ref.get(i).equals(hyp.get(j))) { hit[i] = true; i++; j++; }
            else if (d[i + 1][j] >= d[i][j + 1]) i++;
            else j++;
        }
        return hit;
    }

    /** Asıl cümleyi kaçırılan kelimeler kırmızı olacak şekilde boyar; yüzdeyi döndürür. */
    private int colorMatch(TextView tv, String ref, String said) {
        List<String> refW = words(ref);
        boolean[] hit = matchWords(refW, words(said));
        int ok = 0;
        for (boolean h : hit) if (h) ok++;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int wi = 0;
        for (String tok : ref.split("\\s+")) {
            int start = sb.length();
            sb.append(tok).append(' ');
            boolean missed = false;
            for (int k = words(tok).size(); k > 0; k--, wi++) if (wi < hit.length && !hit[wi]) missed = true;
            if (missed) {
                sb.setSpan(new ForegroundColorSpan(Ui.RED), start, start + tok.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), start, start + tok.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        tv.setText(sb);
        return refW.isEmpty() ? 0 : Math.round(100f * ok / refW.size());
    }

    // ================================================================ 0) SHADOWING

    private JSONArray shItems;
    private int shIdx = 0, shBatch = 0, shSum = 0, shCount = 0;
    private boolean shHide = false;
    private String shResult = null;   // biten setin sonucu; ekran yeniden çizilince seviye ikinci kez değişmesin

    private void renderShadow() {
        int lvl = store.shadowLevel();
        addText("Seviye " + lvl + "/5 — cümleyi dinle, hemen ardından aynı ritim ve tonla tekrar et. "
                + (store.hasAzure() ? "🎯 Telaffuz ölçümü açık (Azure). Ortalaman 85'i geçince seviye yükselir."
                                    : "Ortalaman %90'ı geçince seviye yükselir. (Gerçek telaffuz puanı için Ayarlar'dan Azure anahtarı ekleyebilirsin.)"), 14, Ui.MUTED, false, 0);
        if (shItems != null && shIdx < shItems.length()) { showShadowItem(); return; }
        if (shItems != null) { finishShadowSet(); return; }
        addText("⏳ Cümleler hazırlanıyor…", 15, Ui.MUTED, false, 12);
        shKey = "shadow_" + Store.today() + "_" + lvl + "_" + shBatch;
        final List<String> practised = store.recent(Store.R_SENTENCE);
        final boolean cached = store.cache(shKey) != null;   // çıkıp girince: bu set zaten hazırlanmış
        final String situation = Variety.pick(Variety.SITUATIONS, store.recent(Store.R_SITUATION));
        String form = Variety.FORMS[cached ? 0 : store.nextShadowForm() % Variety.FORMS.length];
        String sys = "You create shadowing practice for a Turkish adult who reads English well (C1) but is weak at speaking. "
                + "Situation: " + situation + ". Write " + form + ". "
                + "Difficulty: " + SHADOW_LEVEL[lvl - 1] + ". Use natural spoken English that is useful to reuse in the learner's own conversations. "
                + "Be specific to the situation, with concrete details. Vary the grammar, tenses, sentence types and vocabulary; no two sentences may start with the same two words, "
                + "and avoid worn-out openers such as \"To be honest\", \"I totally agree\", \"I was wondering\", \"I'm looking forward to\" and \"It depends on\". "
                + (practised.isEmpty() ? "" : "The learner has already practised the sentences below. Do not repeat or paraphrase them, and do not reuse their patterns or key expressions:"
                    + Variety.bullets(practised, 60) + "\n")
                + "Return JSON: {\"items\": [objects {\"en\": sentence, \"tr\": natural Turkish translation}]}";
        ask(shKey, sys, userMsg("Create the set."), 0.9, j -> {
            JSONArray items = j.optJSONArray("items");
            if (items == null || items.length() == 0) {   // bozuk/boş cevap: sonsuz döngüye girme, yeni setle tekrar dene
                shBatch++;
                addText("⚠️ Cümleler alınamadı.", 14, Ui.AMBER, false, 8);
                Button r = control("Tekrar dene", Ui.ACCENT);
                r.setOnClickListener(v -> renderStage());
                return;
            }
            if (!j.optBoolean("checked")) {   // yeni set (ya da hazırlanırken ekrandan çıkılmış)
                items = Variety.withoutRepeats(items, practised);
                try { store.putCache(shKey, new JSONObject().put("items", items).put("checked", true).toString()); } catch (Exception ignored) { }
                List<String> now = new ArrayList<>();
                for (int k = 0; k < items.length(); k++) {
                    JSONObject o = items.optJSONObject(k);
                    if (o != null) now.add(o.optString("en"));
                }
                store.addRecent(Store.R_SENTENCE, now, 300);
                if (!cached) store.addRecent(Store.R_SITUATION, situation, Variety.SITUATIONS.length - 6);
            }
            shItems = items;
            shIdx = 0; shSum = 0; shCount = 0; shResult = null;
            saveShadow();
            renderStage();
        }, () -> { Button r = control("Tekrar dene", Ui.ACCENT); r.setOnClickListener(v -> renderStage()); });
    }

    private String shKey = "";   // açık setin önbellek anahtarı

    /** Setin neresinde kalındığını saklar. */
    private void saveShadow() {
        try {
            store.setShadowState(new JSONObject().put("date", Store.today()).put("batch", shBatch)
                    .put("key", shItems == null ? "" : shKey).put("idx", shIdx).put("sum", shSum).put("count", shCount)
                    .put("azure", shAzure).put("result", shResult == null ? "" : shResult).toString());
        } catch (Exception ignored) { }
    }

    /** Aynı gün içinde tekrar girilince kalınan cümleden devam eder. */
    private void restoreShadow() {
        try {
            JSONObject o = new JSONObject(store.shadowState());
            if (!Store.today().equals(o.optString("date"))) return;
            shBatch = o.optInt("batch");
            String key = o.optString("key"), cached = store.cache(key);
            if (key.isEmpty() || cached == null) return;
            JSONArray items = new JSONObject(cached).optJSONArray("items");
            if (items == null || items.length() == 0) return;
            shKey = key;
            shItems = items;
            shIdx = o.optInt("idx"); shSum = o.optInt("sum"); shCount = o.optInt("count");
            shAzure = o.optBoolean("azure");
            shResult = o.optString("result").isEmpty() ? null : o.optString("result");
        } catch (Exception ignored) { }   // kayıt yok ya da bozuk: baştan başla
    }

    private void showShadowItem() {
        JSONObject it = shItems.optJSONObject(shIdx);
        if (it == null) { shIdx++; renderStage(); return; }
        final String en = it.optString("en"), tr = it.optString("tr");
        final float rate = SHADOW_RATE[store.shadowLevel() - 1];
        String avg = shCount > 0 ? "   •   Ortalama: %" + (shSum / shCount) : "";
        addText("Cümle " + (shIdx + 1) + " / " + shItems.length() + avg, 16, Ui.TEXT, true, 14);

        LinearLayout c = Ui.column(this);
        final TextView enTv = Ui.text(this, shHide ? "🙈 Metin gizli (sadece dinle)" : en, 19, shHide ? Ui.MUTED : Ui.TEXT, true);
        c.addView(enTv);
        c.addView(Ui.text(this, "🇹🇷 " + tr, 14, Ui.MUTED, false), Ui.matchWrap(this, 6));
        Button hide = smallBtn(shHide ? "📄 Metni göster" : "🙈 Metni gizle (daha zor)");
        hide.setOnClickListener(v -> { shHide = !shHide; renderStage(); });
        c.addView(hide, Ui.matchWrap(this, 6));
        target.addView(Ui.card(this, c), Ui.matchWrap(this, 8));

        final TextView live = addText("", 16, Ui.TEXT, false, 10);
        final LinearLayout result = Ui.column(this);
        target.addView(result, Ui.matchWrap(this, 6));

        Button go = control("▶️ Dinle ve tekrarla", Ui.ACCENT);
        Button listen = control("🔊 Sadece dinle", Ui.CARD);
        Button next = control("➡️ Sonraki", Ui.CARD);
        listen.setOnClickListener(v -> speak(en, rate, null));
        next.setOnClickListener(v -> { shIdx++; renderStage(); });
        go.setOnClickListener(v -> {
            result.removeAllViews();
            if (store.hasAzure()) { speak(en, rate, () -> azureRecord(en, live, result, go)); return; }
            speak(en, rate, () -> recordSentence(en, live, (said, secs) -> {
                live.setText("Sen: " + (said.isEmpty() ? "(duyulamadı)" : said));
                live.setTextColor(Ui.MUTED);
                TextView ref = Ui.text(this, "", 18, Ui.TEXT, false);
                int pct = colorMatch(ref, en, said);
                shSum += pct; shCount++; shAzure = false;
                int col = pct >= 90 ? Ui.GREEN : pct >= 70 ? Ui.AMBER : Ui.RED;
                result.addView(Ui.text(this, "Doğruluk: %" + pct + (pct >= 90 ? "  👏" : ""), 21, col, true));
                result.addView(Ui.text(this, "Kırmızı = kaçırdığın kelimeler:", 13, Ui.MUTED, false), Ui.matchWrap(this, 4));
                result.addView(ref);
                go.setText("🔁 Tekrar dene");
                scrollDown();
            }, shHide ? null : en));
        });
    }

    // ---------------------------------------------------------------- Azure ile telaffuz ölçümü

    private Azure.Recorder azRec;
    private int azToken = 0;
    private boolean shAzure = false;

    private void azureRecord(String en, TextView live, LinearLayout result, Button go) {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            toast("Önce mikrofon iznini ver, sonra tekrar dene.");
            return;
        }
        if (tts != null) tts.stop();
        afterSpeak = null;
        live.setText("🎤 Şimdi konuş!");
        live.setTextColor(Ui.GREEN);
        showStopButton(true);
        setLive("🎤 Şimdi konuş!");
        final int token = ++azToken;
        final int myStage = stage;
        azRec = new Azure.Recorder();
        azRec.start(25, new Azure.Listener() {
            @Override public void onSpeechStart() {
                if (token == azToken) { live.setText("🎤 Dinliyorum… bitince sus ya da ⏹'e bas"); setLive("🎤 Dinliyorum…"); }
            }
            @Override public void onDone(byte[] pcm, boolean heard) {
                if (token != azToken || stage != myStage || isFinishing()) return;
                azRec = null;
                showStopButton(false);
                go.setText("🔁 Tekrar dene");
                if (!heard || pcm.length < 16000) {
                    live.setText("Ses algılanmadı — \"Şimdi konuş!\" yazısını görünce biraz daha yüksek sesle söyle.");
                    live.setTextColor(Ui.AMBER);
                    return;
                }
                live.setText("📝 Telaffuzun değerlendiriliyor…");
                live.setTextColor(Ui.MUTED);
                final String key = store.azureKey(), region = store.azureRegion();
                bg.execute(() -> {
                    try {
                        JSONObject nb = Azure.assess(key, region, pcm, en);
                        ui.post(() -> { if (token == azToken && stage == myStage) showAzureResult(nb, en, live, result); });
                    } catch (Exception e) {
                        ui.post(() -> {
                            if (token != azToken || stage != myStage) return;
                            live.setText("⚠️ " + e.getMessage());
                            live.setTextColor(Ui.AMBER);
                        });
                    }
                });
            }
        }, ui);
    }

    private void showAzureResult(JSONObject nb, String en, TextView live, LinearLayout result) {
        if (nb == null) {
            live.setText("Konuşman anlaşılamadı, tekrar dene.");
            live.setTextColor(Ui.AMBER);
            return;
        }
        JSONObject sc = Azure.scores(nb);
        int pron = (int) Math.round(sc.optDouble("PronScore", sc.optDouble("AccuracyScore", 0)));
        shSum += pron; shCount++; shAzure = true;
        live.setText("Sen: " + nb.optString("Display", nb.optString("Lexical")));
        live.setTextColor(Ui.MUTED);

        int col = pron >= 80 ? Ui.GREEN : pron >= 60 ? Ui.AMBER : Ui.RED;
        result.addView(Ui.text(this, "Telaffuz puanı: " + pron + "/100" + (pron >= 85 ? "  👏" : ""), 21, col, true));
        StringBuilder parts = new StringBuilder();
        addScore(parts, "Doğruluk", sc.optDouble("AccuracyScore", Double.NaN));
        addScore(parts, "Akıcılık", sc.optDouble("FluencyScore", Double.NaN));
        addScore(parts, "Tamlık", sc.optDouble("CompletenessScore", Double.NaN));
        addScore(parts, "Tonlama", sc.optDouble("ProsodyScore", Double.NaN));
        result.addView(Ui.text(this, parts.toString(), 14, Ui.TEXT, false), Ui.matchWrap(this, 2));

        // Kelime kelime: renk = doğruluk; dokununca o kelimedeki seslerin puanı
        final TextView detail = Ui.text(this, "", 15, Ui.TEXT, false);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        StringBuilder weak = new StringBuilder();
        JSONArray words = nb.optJSONArray("Words");
        if (words != null) for (int i = 0; i < words.length(); i++) {
            JSONObject w = words.optJSONObject(i);
            if (w == null) continue;
            JSONObject ws = Azure.scores(w);
            final String word = w.optString("Word");
            String err = ws.optString("ErrorType", "None");
            if ("Insertion".equals(err)) continue;          // fazladan söylenen kelime
            double acc = ws.optDouble("AccuracyScore", 0);
            int wc = "Omission".equals(err) ? Ui.MUTED : acc >= 80 ? Ui.GREEN : acc >= 60 ? Ui.AMBER : Ui.RED;
            int st = sb.length();
            sb.append(word);
            final StringBuilder ph = new StringBuilder();
            JSONArray phs = w.optJSONArray("Phonemes");
            if (phs != null) for (int k = 0; k < phs.length(); k++) {
                JSONObject p = phs.optJSONObject(k);
                if (p == null) continue;
                double pa = Azure.scores(p).optDouble("AccuracyScore", 0);
                String sym = p.optString("Phoneme");
                ph.append(ph.length() > 0 ? "   " : "").append("/").append(sym).append("/ ").append(Math.round(pa));
                if (pa < 60 && !"Omission".equals(err) && weak.length() < 120)
                    weak.append(weak.length() > 0 ? ",  " : "").append("/").append(sym).append("/ (").append(word).append(")");
            }
            final String info = "Omission".equals(err) ? word + " — bu kelimeyi atladın."
                    : word + " — " + Math.round(acc) + "/100" + (ph.length() > 0 ? "\nSesler:  " + ph : "");
            final int fwc = wc;
            sb.setSpan(new android.text.style.ClickableSpan() {
                @Override public void onClick(View v) {
                    detail.setText("🔍 " + info);
                    speak(word, 0.85f, null);
                }
                @Override public void updateDrawState(android.text.TextPaint ds) { ds.setColor(fwc); ds.setUnderlineText(false); }
            }, st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new StyleSpan(Typeface.BOLD), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if ("Omission".equals(err))
                sb.setSpan(new android.text.style.StrikethroughSpan(), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("  ");
        }
        TextView wordsTv = Ui.text(this, "", 20, Ui.TEXT, false);
        wordsTv.setText(sb, TextView.BufferType.SPANNABLE);
        wordsTv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        wordsTv.setHighlightColor(android.graphics.Color.TRANSPARENT);
        result.addView(Ui.text(this, "Yeşil iyi • Sarı orta • Kırmızı zayıf • Gri çizili: atladın. Kelimeye dokun → hangi seste zorlandığını gör.", 12, Ui.MUTED, false), Ui.matchWrap(this, 8));
        result.addView(wordsTv, Ui.matchWrap(this, 4));
        result.addView(detail, Ui.matchWrap(this, 4));
        if (weak.length() > 0)
            result.addView(Ui.text(this, "🎯 Zorlandığın sesler: " + weak, 15, Ui.AMBER, true), Ui.matchWrap(this, 8));
        scrollDown();
    }

    private static void addScore(StringBuilder b, String name, double v) {
        if (Double.isNaN(v)) return;
        b.append(b.length() > 0 ? "   •   " : "").append(name).append(" ").append(Math.round(v));
    }

    private void finishShadowSet() {
        if (shResult == null) { shResult = closeShadowSet(); saveShadow(); }
        addText(shResult, 18, Ui.GREEN, true, 14);
        Button again = control("📋 Yeni set", Ui.ACCENT);
        again.setOnClickListener(v -> { shBatch++; shItems = null; renderStage(); });
        Button go = control("💬 Sohbete geç", Ui.CARD);
        go.setOnClickListener(v -> switchStage(1));
    }

    /** Set bitince bir kez çağrılır: seviyeyi ayarlar, sonuç yazısını döndürür. */
    private String closeShadowSet() {
        int avg = shCount > 0 ? shSum / shCount : 0;
        int lvl = store.shadowLevel();
        String msg;
        int upAt = shAzure ? 85 : 90;   // Azure telaffuz puanı daha sıkı
        if (shCount >= 6 && avg >= upAt && lvl < 5) { store.setShadowLevel(lvl + 1); msg = "🎉 Ortalama %" + avg + " — Seviye " + (lvl + 1) + "'e çıktın!"; }
        else if (shCount >= 6 && avg < 60 && lvl > 1) { store.setShadowLevel(lvl - 1); msg = "Ortalama %" + avg + " — biraz zorlandın, Seviye " + (lvl - 1) + " ile devam."; }
        else msg = "Set bitti. Ortalama: %" + avg + (shCount < 6 ? " (seviye değişimi için en az 6 cümle tekrar et)" : "");
        return msg;
    }

    // ================================================================ 1) SOHBET KOÇU

    private JSONArray chatHistory;
    private final List<String> userLines = new ArrayList<>();
    private int chatWords = 0, chatSecs = 0, chatTurn = 0, helpUsed = 0;
    private String chatTopic, chatOpening = "";
    private String chatAvoid = "";    // önceki sohbetlerde sorulmuş sorular
    private String lastAiLine = "";
    private String suggestFor = "";   // en son gösterilen "Takıldım" önerisi
    private boolean chatBusy = false, chatEnded = false;
    private boolean chatFailed = false;    // koçun cevabı alınamadı: "Tekrar dene" göster
    private boolean suggesting = false;    // "Takıldım" cevabı hazırlanıyor

    private float chatRate() { return new float[]{0.82f, 0.9f, 0.95f, 1.0f, 1.05f}[store.chatLevel() - 1]; }

    private String chatSystem() {
        int lvl = store.chatLevel();
        return "You are a friendly English conversation partner and speaking coach for a Turkish adult who reads English at C1 level but is weak at speaking and wants to become a confident, fluent speaker. "
                + CHAT_LEVEL[lvl - 1] + " Topic to start with: " + chatTopic + " (you may let the conversation move naturally). "
                + (chatTurn == 0 ? chatOpening + " Do not start with a standard greeting like \"Hi there\" or \"How are you\". " : "")
                + "Vary how you react and how you ask: do not begin replies the same way twice, and mix question types (a detail, a reason, a comparison, a 'what if', a story). "
                + (chatAvoid.isEmpty() ? "" : "In earlier conversations you already asked the questions below; do not ask them or close variations again:" + chatAvoid + "\n")
                + "Keep your reply short (1-3 sentences, at most about 40 words) in natural spoken English, and ALWAYS end with exactly one open question that invites a longer answer. "
                + "Build on what the user just said with genuine follow-up questions, like a real person. If the user's answer is very short, encourage them to say more (e.g. ask for an example or a reason). "
                + "The user's text comes from speech-to-text: ignore punctuation, capitalisation and obvious recognition errors. "
                + "Return JSON: {\"reply\": your next message, "
                + "\"fix\": null, or the ONE most important real grammar or word-choice error in the user's last message as {\"said\": the user's words containing the error, \"better\": the natural corrected sentence, \"why_tr\": very short plain Turkish explanation}, "
                + "\"good_tr\": very short Turkish praise for one specific thing the user did well, or \"\"}. Do not correct tiny style issues; if there is no real error, fix must be null.";
    }

    private void renderChat() {
        if (chatHistory == null || chatBox == null) { startChat(); return; }
        if (chatBox.getParent() != null) ((LinearLayout) chatBox.getParent()).removeView(chatBox);
        body.addView(chatBox);
        target = chatBox;
        rebuildChatControls();
        scrollDown();
    }

    private void startChat() {
        int lvl = store.chatLevel();
        String[] topics = Variety.CHAT_TOPICS[lvl - 1];
        chatTopic = Variety.pick(topics, store.recent(Store.R_TOPIC));
        chatOpening = Variety.any(Variety.OPENINGS);
        chatAvoid = Variety.bullets(store.recent(Store.R_QUESTION), 30);
        chatHistory = new JSONArray();
        userLines.clear();
        chatWords = 0; chatSecs = 0; chatTurn = 0; chatEnded = false; lastAiLine = ""; helpUsed = 0;
        chatFailed = false; suggesting = false; suggestFor = "";
        body.removeAllViews();
        chatBox = Ui.column(this);
        body.addView(chatBox);
        target = chatBox;
        addText("Sohbet seviyesi " + lvl + "/5  •  Konu: " + chatTopic, 15, Ui.ACCENT, true, 0);
        addText("Rahat ol, hata yapmak serbest. Uzun ve tam cümlelerle cevap vermeye çalış. Ne diyeceğini bulamazsan \"💡 Takıldım\"a bas: örnek bir cevap çıkar, onu sesli söylersin.", 13, Ui.MUTED, false, 4);
        try { chatHistory.put(Gemini.msg("user", "(Start the conversation now.)")); } catch (Exception ignored) { }
        askAi();
    }

    private void askAi() {
        chatBusy = true;
        chatFailed = false;
        rebuildChatControls();
        status.setText("💭 Düşünüyor…");
        ask(null, chatSystem(), chatHistory, 0.8, j -> {
            chatBusy = false;
            status.setText("");
            String reply = str(j, "reply");
            if (reply.isEmpty()) {
                addText("⚠️ Koçtan boş cevap geldi. \"Tekrar dene\"ye bas.", 13, Ui.AMBER, false, 8);
                chatFailed = true;
                rebuildChatControls();
                scrollDown();
                return;
            }
            try { chatHistory.put(Gemini.msg("model", reply)); } catch (Exception ignored) { }
            if (chatTurn == 0) store.addRecent(Store.R_TOPIC, chatTopic, 60);   // koç cevap verdi: konu kullanıldı
            store.addRecent(Store.R_QUESTION, Variety.lastQuestion(reply), 60);
            JSONObject fix = j.optJSONObject("fix");
            String good = str(j, "good_tr");
            if (fix != null && !str(fix, "better").isEmpty()) showFix(fix);
            else if (!good.isEmpty() && chatTurn > 0) addText("👍 " + good, 14, Ui.GREEN, false, 6);
            addAiBubble(reply);
            rebuildChatControls();
            speak(reply, chatRate(), null);
        }, () -> {
            chatBusy = false;
            status.setText("");
            chatFailed = true;   // son mesaj yanıtsız kaldı: tekrar denenebilsin
            rebuildChatControls();
        });
    }

    // ---------------------------------------------------------------- Dokununca çeviri

    private static final java.util.regex.Pattern WORD = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z'’-]*");
    private final java.util.HashMap<String, String> trCache = new java.util.HashMap<>();
    private final java.util.HashMap<String, String> wordCache = new java.util.HashMap<>();

    /** Metni kelimeleri dokunulabilir şekilde ekler; altına (gizli) çeviri satırı koyar. */
    private void tappable(LinearLayout parent, String text, float size, int color, boolean bold, String knownTr) {
        if (knownTr != null && !knownTr.isEmpty()) trCache.put(text, knownTr);
        TextView tv = Ui.text(this, "", size, color, bold);
        final TextView detail = Ui.text(this, "", 15, Ui.TEXT, false);
        detail.setBackground(Ui.round(0xFF0F172A, Ui.dp(this, 10)));
        int p = Ui.dp(this, 10);
        detail.setPadding(p, p, p, p);
        detail.setVisibility(View.GONE);
        detail.setOnClickListener(v -> detail.setVisibility(View.GONE));
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        java.util.regex.Matcher m = WORD.matcher(text);
        while (m.find()) {
            final String w = m.group();
            sb.setSpan(new android.text.style.ClickableSpan() {
                @Override public void onClick(View v) { showMeaning(w, text, detail); }
                @Override public void updateDrawState(android.text.TextPaint ds) { ds.setColor(color); ds.setUnderlineText(false); }
            }, m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tv.setText(sb, TextView.BufferType.SPANNABLE);
        tv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        tv.setHighlightColor(android.graphics.Color.TRANSPARENT);
        parent.addView(tv, Ui.matchWrap(this, 4));
        parent.addView(detail, Ui.matchWrap(this, 6));
    }

    private void showMeaning(String word, String sentence, TextView detail) {
        detail.setTag(word);
        detail.setVisibility(View.VISIBLE);
        final String wKey = word.toLowerCase(Locale.US) + "|" + sentence.hashCode();
        renderMeaning(detail, word, wordCache.get(wKey), trCache.get(sentence));
        if (wordCache.get(wKey) != null && trCache.get(sentence) != null) return;
        final boolean needTr = trCache.get(sentence) == null;
        String sys = "You are an English-Turkish dictionary for a C1 learner. Give the Turkish meaning of the English word AS USED in the sentence "
                + "(if it is part of a phrasal verb or idiom there, give the whole expression)"
                + (needTr ? ", and a natural Turkish translation of the whole sentence" : "")
                + ". Return JSON: {\"word\": \"<English word or expression> — <short Turkish meaning>\"" + (needTr ? ", \"sentence_tr\": string" : "") + "}";
        final int myStage = stage;
        bg.execute(() -> {
            try {
                JSONObject j = new JSONObject(clean(ai.generate(sys, userMsg("Word: " + word + "\nSentence: " + sentence), true, 0.2)));
                ui.post(() -> {
                    if (!j.optString("word").isEmpty()) wordCache.put(wKey, j.optString("word"));
                    if (!j.optString("sentence_tr").isEmpty()) trCache.put(sentence, j.optString("sentence_tr"));
                    if (stage == myStage && word.equals(detail.getTag()))
                        renderMeaning(detail, word, wordCache.get(wKey), trCache.get(sentence));
                });
            } catch (Exception e) {
                ui.post(() -> { if (word.equals(detail.getTag())) detail.setText("⚠️ Anlam alınamadı, tekrar dokun."); });
            }
        });
    }

    private void renderMeaning(TextView detail, String word, String wm, String tr) {
        detail.setText("🔤 " + (wm == null ? word + " — …" : wm) + "\n🇹🇷 " + (tr == null ? "…" : tr));
    }

    private void addAiBubble(String text) {
        lastAiLine = text;
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 14)));
        int p = Ui.dp(this, 12);
        box.setPadding(p, p, p, p);
        TextView head = Ui.text(this, "Koç  🔊 dinle", 12, Ui.ACCENT, true);
        head.setOnClickListener(v -> speak(text, chatRate(), null));
        box.addView(head);
        tappable(box, text, 17, Ui.TEXT, false, null);   // kelimeye dokun → anlamı + cümlenin Türkçesi
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        lp.rightMargin = Ui.dp(this, 36);
        target.addView(box, lp);
        scrollDown();
    }

    private void addUserBubble(String text) {
        TextView t = Ui.text(this, text, 16, Ui.TEXT, false);
        t.setBackground(Ui.round(0xFF1E3A8A, Ui.dp(this, 14)));
        int p = Ui.dp(this, 12);
        t.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        lp.leftMargin = Ui.dp(this, 36);
        lp.gravity = Gravity.END;
        target.addView(t, lp);
        scrollDown();
    }

    /** Tek düzeltme kartı: düzeltilmiş cümleyi dinle ve sesli tekrar et. */
    private void showFix(JSONObject fix) {
        final String better = fix.optString("better");
        LinearLayout c = Ui.column(this);
        c.addView(Ui.text(this, "✏️ Küçük bir düzeltme", 14, Ui.AMBER, true));
        c.addView(Ui.text(this, "Sen: " + fix.optString("said"), 14, Ui.MUTED, false), Ui.matchWrap(this, 4));
        c.addView(Ui.text(this, "✅ " + better, 17, Ui.GREEN, true), Ui.matchWrap(this, 4));
        c.addView(Ui.text(this, fix.optString("why_tr"), 14, Ui.TEXT, false), Ui.matchWrap(this, 4));
        final TextView res = Ui.text(this, "", 15, Ui.TEXT, false);
        Button say = smallBtn("🎤 Doğrusunu sesli söyle");
        Button hear = smallBtn("🔊 Dinle");
        hear.setOnClickListener(v -> speak(better, chatRate(), null));
        say.setOnClickListener(v -> recordSentence(better, res, (said, secs) -> {
            int pct = colorMatch(res, better, said);
            res.append(pct >= 85 ? "\n✅ Harika, doğru söyledin!" : "\n🔁 %" + pct + " — bir kez daha dene.");
        }, better));
        LinearLayout r = Ui.row(this);
        r.addView(say, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2));
        r.addView(hear, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        c.addView(r, Ui.matchWrap(this, 6));
        c.addView(res, Ui.matchWrap(this, 4));
        target.addView(Ui.card(this, c), Ui.matchWrap(this, 8));
        store.addPhrase(better, "✏️ " + fix.optString("why_tr"));   // hata defteri
    }

    private void rebuildChatControls() {
        controls.removeAllViews();
        if (stopBtn != null && stopBtn.getParent() != null) ((LinearLayout) stopBtn.getParent()).removeView(stopBtn);
        if (chatEnded) {
            Button again = control("💬 Yeni sohbet (başka konu)", Ui.ACCENT);
            again.setEnabled(!chatBusy); again.setAlpha(chatBusy ? 0.4f : 1f);   // değerlendirme bitmeden yeni sohbet başlamasın
            again.setOnClickListener(v -> { chatHistory = null; renderStage(); });
            return;
        }
        if (chatFailed) {
            Button retry = control("Tekrar dene", Ui.ACCENT);
            retry.setOnClickListener(v -> askAi());
        }
        Button talk = control("🎤 Cevapla", Ui.ACCENT);
        talk.setTextSize(20);
        LinearLayout r = Ui.row(this);
        Button help = Ui.button(this, "💡 Takıldım", Ui.CARD);
        help.setTextSize(14);
        Button end = Ui.button(this, "🏁 Bitir ve değerlendir", Ui.CARD);
        end.setTextSize(14);
        r.addView(help, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.leftMargin = Ui.dp(this, 6);
        r.addView(end, lp);
        controls.addView(r, Ui.matchWrap(this, 4));

        boolean can = !chatBusy && !chatFailed && !lastAiLine.isEmpty();
        talk.setEnabled(can); talk.setAlpha(can ? 1f : 0.4f);
        help.setEnabled(can); help.setAlpha(can ? 1f : 0.4f);
        end.setEnabled(!chatBusy); end.setAlpha(chatBusy ? 0.4f : 1f);

        talk.setOnClickListener(v -> {
            final TextView live = addText("", 16, Ui.TEXT, false, 10);
            scrollDown();
            record(90, "en-US", live, (said, secs) -> {
                target.removeView(live);
                if (said.isEmpty()) { toast("Seni duyamadım, tekrar dene."); return; }
                onUserSaid(said, secs);
            }, lastAiLine);
        });
        help.setOnClickListener(v -> suggestAnswer());
        end.setOnClickListener(v -> endChat());
    }

    private void onUserSaid(String said, int secs) {
        suggestFor = "";   // önceki öneriler artık geçersiz
        chatTurn++;
        userLines.add(said);
        chatWords += words(said).size();
        chatSecs += secs;
        addUserBubble(said);
        try { chatHistory.put(Gemini.msg("user", said)); } catch (Exception ignored) { }
        askAi();
    }

    /** Takılınca: Türkçe söyle → İngilizcesini gör, sonra kendin söyle. */
    /** Takıldım: koçun son sorusuna seviyeye uygun hazır bir İngilizce cevap öner; kullanıcı onu sesli söyler. */
    private void suggestAnswer() {
        if (chatBusy || suggesting || lastAiLine.isEmpty()) return;
        suggesting = true;
        final int turn = chatTurn;
        final JSONArray chat = chatHistory;
        final TextView wait = addText("💡 Örnek cevap hazırlanıyor…", 14, Ui.MUTED, false, 10);
        scrollDown();
        JSONArray ctx = new JSONArray();
        try {
            for (int i = 0; i < chatHistory.length(); i++) ctx.put(chatHistory.get(i));
            ctx.put(Gemini.msg("user", "(I am stuck. Suggest what I could answer to your last question.)"));
        } catch (Exception ignored) { }
        List<String> used = store.recent(Store.R_ANSWER);
        String sys = "You help a Turkish learner (reads English at C1, weak at speaking) who is stuck in a spoken conversation at level "
                + store.chatLevel() + "/5. Write a natural, spoken-style answer to the coach's LAST question, in the first person, as the learner would say it. "
                + "Make it a good model: 2-4 sentences (about 25-55 words), a clear answer plus one reason or example, using natural everyday phrases, contractions and simple linking words. "
                + (used.isEmpty() ? "" : "Earlier model answers started with the words below; start differently and build the answer with different expressions:" + Variety.bullets(used, 15) + "\n")
                + "Keep it believable and general (no rare facts). Return JSON: {\"answer\": the English answer, \"tr\": its Turkish translation, "
                + "\"phrases\": [2-3 objects {\"en\": a useful chunk from the answer, \"tr\": Turkish}]}";
        ask(null, sys, ctx, 0.7, j -> {
            if (chat != chatHistory) return;   // yeni sohbet başlamış
            suggesting = false;
            target.removeView(wait);
            if (turn != chatTurn || chatEnded) return;   // bu arada cevap verildi: öneri artık eski soruya ait
            final String en = str(j, "answer");
            if (en.isEmpty()) { toast("Örnek cevap alınamadı, tekrar dene."); return; }
            suggestFor = en;
            store.addRecent(Store.R_ANSWER, Variety.opener(en, 5), 15);
            LinearLayout c = Ui.column(this);
            c.addView(Ui.text(this, "💡 Şöyle cevap verebilirsin:", 13, Ui.ACCENT, true));
            tappable(c, en, 18, Ui.TEXT, true, j.optString("tr"));   // Türkçesi sadece dokununca
            JSONArray ph = j.optJSONArray("phrases");
            if (ph != null) for (int i = 0; i < ph.length(); i++) {
                JSONObject o = ph.optJSONObject(i);
                if (o == null) continue;
                store.addPhrase(o.optString("en"), o.optString("tr"));   // ekranda gösterme, sadece deftere ekle
            }
            c.addView(Ui.text(this, "Önce dinle, sonra \"🎤 Bunu söyle\"ye bas ve cevabı kendi sesinle söyle. İstersen değiştirerek söyleyebilirsin.", 13, Ui.MUTED, false), Ui.matchWrap(this, 6));
            final TextView res = Ui.text(this, "", 15, Ui.TEXT, false);
            Button hear = smallBtn("🔊 Dinle");
            Button say = smallBtn("🎤 Bunu söyle");
            hear.setOnClickListener(v -> speak(en, chatRate(), null));
            say.setOnClickListener(v -> record(60, "en-US", res, (said, secs) -> {
                if (said.isEmpty()) { toast("Seni duyamadım, tekrar dene."); return; }
                int pct = colorMatch(res, en, said);
                res.append("\n" + (pct >= 80 ? "✅ Çok iyi! (%" + pct + ")" : "👍 %" + pct + " — sohbete devam ediyoruz."));
                say.setEnabled(false); say.setAlpha(0.4f);
                if (chatBusy || chatEnded || !en.equals(suggestFor)) return;   // eski öneri: sohbet zaten ilerledi
                helpUsed++;
                onUserSaid(said, secs);   // söylediğin cevap sohbete gider
            }, en));
            LinearLayout r = Ui.row(this);
            r.addView(hear, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(say, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2));
            c.addView(r, Ui.matchWrap(this, 6));
            c.addView(res, Ui.matchWrap(this, 4));
            Button tr = smallBtn("🇹🇷 Kendi fikrimi Türkçe söyleyeyim");
            tr.setOnClickListener(v -> turkishHelp());
            c.addView(tr, Ui.matchWrap(this, 4));
            target.addView(Ui.card(this, c), Ui.matchWrap(this, 8));
            scrollDown();
            if (!recActive) speak(en, chatRate(), null);   // konuşmaya başladıysa kaydı bölme
        }, () -> { suggesting = false; target.removeView(wait); });
    }

    private void turkishHelp() {
        final TextView live = addText("", 15, Ui.MUTED, false, 10);
        addText("🇹🇷 Söylemek istediğini Türkçe söyle…", 14, Ui.ACCENT, true, 2);
        scrollDown();
        record(30, "tr-TR", live, (tr, secs) -> {
            if (tr.isEmpty()) { toast("Duyamadım, tekrar dene."); return; }
            live.setText("🇹🇷 " + tr);
            String sys = "Translate what a Turkish learner wants to say into ONE natural spoken English sentence, at a level suitable for conversation level "
                    + store.chatLevel() + "/5, fitting this conversation. Return JSON: {\"en\": sentence, \"key\": the key word or phrase they were missing, \"key_tr\": its Turkish}";
            ask(null, sys, userMsg("Conversation so far, last question: " + lastAiLine + "\nThe learner wants to say (Turkish): " + tr), 0.3, j -> {
                final String en = str(j, "en");
                if (en.isEmpty()) { toast("Çevrilemedi, tekrar dene."); return; }
                LinearLayout c = Ui.column(this);
                c.addView(Ui.text(this, "💡 Şöyle diyebilirsin:", 13, Ui.ACCENT, true));
                c.addView(Ui.text(this, en, 17, Ui.TEXT, true), Ui.matchWrap(this, 4));
                if (!j.optString("key").isEmpty())
                    c.addView(Ui.text(this, j.optString("key") + " = " + j.optString("key_tr"), 14, Ui.MUTED, false), Ui.matchWrap(this, 4));
                c.addView(Ui.text(this, "Şimdi 🎤 Cevapla'ya basıp kendin söyle (kendi kelimelerinle devam edebilirsin).", 13, Ui.MUTED, false), Ui.matchWrap(this, 6));
                Button hear = smallBtn("🔊 Dinle");
                hear.setOnClickListener(v -> speak(en, chatRate(), null));
                c.addView(hear, Ui.matchWrap(this, 4));
                target.addView(Ui.card(this, c), Ui.matchWrap(this, 6));
                store.addPhrase(j.optString("key").isEmpty() ? en : j.optString("key"),
                        j.optString("key_tr").isEmpty() ? tr : j.optString("key_tr"));
                scrollDown();
            }, null);
        });
    }

    private void endChat() {
        cancelAll();
        chatEnded = true;
        rebuildChatControls();
        if (userLines.size() < 2) {
            addText("Değerlendirme için en az 2 cevap vermelisin. Yeni bir sohbet başlatabilirsin.", 15, Ui.AMBER, true, 12);
            scrollDown();
            return;
        }
        final int wpm = chatSecs > 0 ? Math.round(chatWords * 60f / chatSecs) : 0;
        final int avgLen = Math.round((float) chatWords / userLines.size());
        StringBuilder t = new StringBuilder();
        for (String l : userLines) t.append("- ").append(l).append("\n");
        chatBusy = true;
        rebuildChatControls();
        final TextView wait = addText("📝 Konuşman değerlendiriliyor…", 15, Ui.MUTED, false, 14);
        scrollDown();
        String sys = "You are a supportive English speaking coach. Below are a Turkish learner's spoken answers (speech-to-text) from a conversation at level "
                + store.chatLevel() + "/5. Assess fluency (length and development of answers), grammar, vocabulary range and naturalness. "
                + "Return JSON: {\"summary_tr\": 2 short, encouraging but honest Turkish sentences, "
                + "\"top_errors\": [up to 3 recurring mistakes as {\"pattern_tr\": short Turkish name of the mistake, \"wrong\": example from their speech, \"right\": corrected}], "
                + "\"next_goal_tr\": one concrete Turkish goal for the next session, "
                + "\"level_advice\": \"up\" if answers were long, clear and mostly correct for this level, \"down\" if they struggled a lot, otherwise \"same\"}";
        ask(null, sys, userMsg("Answers:\n" + t + "\nAverage answer length: " + avgLen + " words."
                + (helpUsed > 0 ? "\nNote: in " + helpUsed + " of these answers the learner repeated a suggested model answer, so do NOT recommend a level up unless their own answers were also strong." : "")), 0.3, j -> {
            chatBusy = false;
            rebuildChatControls();
            target.removeView(wait);
            store.addWpm(wpm);
            int lvl = store.chatLevel();
            String adv = j.optString("level_advice", "same");
            String lvlMsg = "";
            if ("up".equals(adv) && lvl < 5) { store.setChatLevel(lvl + 1); lvlMsg = "🎉 Sohbet seviyen " + (lvl + 1) + "/5 oldu!"; }
            else if ("down".equals(adv) && lvl > 1) { store.setChatLevel(lvl - 1); lvlMsg = "Bir sonraki sohbet biraz daha kolay olacak (seviye " + (lvl - 1) + "/5)."; }

            LinearLayout c = Ui.column(this);
            c.addView(Ui.text(this, "📊 Bu sohbet", 18, Ui.TEXT, true));
            c.addView(Ui.text(this, "⏩ Hız: " + wpm + " kelime/dk   •   Ortalama cevap: " + avgLen + " kelime", 14, Ui.ACCENT, true), Ui.matchWrap(this, 4));
            c.addView(Ui.text(this, j.optString("summary_tr"), 15, Ui.TEXT, false), Ui.matchWrap(this, 6));
            if (!lvlMsg.isEmpty()) c.addView(Ui.text(this, lvlMsg, 15, Ui.GREEN, true), Ui.matchWrap(this, 6));
            target.addView(Ui.card(this, c), Ui.matchWrap(this, 14));

            JSONArray errs = j.optJSONArray("top_errors");
            if (errs != null && errs.length() > 0) {
                addText("🔁 Sık yaptığın hatalar", 17, Ui.TEXT, true, 14);
                for (int i = 0; i < errs.length(); i++) {
                    JSONObject o = errs.optJSONObject(i);
                    if (o == null) continue;
                    LinearLayout e = Ui.column(this);
                    e.addView(Ui.text(this, o.optString("pattern_tr"), 15, Ui.AMBER, true));
                    e.addView(Ui.text(this, "❌ " + o.optString("wrong"), 14, Ui.MUTED, false), Ui.matchWrap(this, 4));
                    e.addView(Ui.text(this, "✅ " + o.optString("right"), 15, Ui.GREEN, false), Ui.matchWrap(this, 2));
                    target.addView(Ui.card(this, e), Ui.matchWrap(this, 8));
                }
            }
            if (!j.optString("next_goal_tr").isEmpty())
                addText("🎯 Sonraki hedef: " + j.optString("next_goal_tr"), 15, Ui.ACCENT, true, 12);
            scrollDown();
        }, () -> {
            chatBusy = false;
            rebuildChatControls();
            target.removeView(wait);
            Button r = control("Değerlendirmeyi tekrar dene", Ui.ACCENT);
            r.setOnClickListener(v -> { chatEnded = false; endChat(); });
        });
    }

    @Override
    protected void onDestroy() {
        if (rec != null) rec.destroy();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        bg.shutdownNow();
        super.onDestroy();
    }
}
