package com.callcoach.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Okuma ve Dinleme — her biri günde 10 dk, TOEFL akademik seviyesinde, soru yok.
 * Okuma: ~1000 kelimelik tek akademik metin. Dinleme: ~1400 kelimelik (~10 dk) ders/tartışma, eş zamanlı metin.
 * Metinlerde kelimeye dokununca kelimenin ve cümlenin Türkçesi çıkar.
 * mode = "read" | "listen"
 */
public class StudyActivity extends Activity {

    static final String[] ACADEMIC = {
            "biology", "geology", "astronomy", "environmental science", "psychology", "anthropology",
            "archaeology", "art history", "music history", "economics", "business", "linguistics",
            "ancient history", "physics", "chemistry", "sociology", "architecture", "ecology",
    };
    static final String[] CAMPUS = {
            "library services", "housing and dormitory rules", "a campus club event", "course registration",
            "a lab safety notice", "the dining hall", "a sports facility", "a professor's office hours",
            "a field trip", "a student job opening", "a campus shuttle change", "a lost-and-found notice",
    };

    private String mode;
    private Store store;
    private Gemini ai;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService spareBg = Executors.newSingleThreadExecutor();   // kelime anlamlarını bekletmesin diye ayrı
    private boolean spareAsked = false;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private ScrollView sv;
    private LinearLayout content;
    private TextView timer, scoreTv;
    private long countingSince = 0;      // 0: süre işlemiyor
    private boolean onScreen = false;    // ekran açık mı
    private boolean contentReady = false;   // metin ekranda mı (yüklenirken ve hatada süre işlemez)
    private long lastTouch = System.currentTimeMillis();
    private int extra = 0;
    private boolean doneToastShown = false;
    private int correct = 0, answered = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = Store.READ;
        store = new Store(this);
        ai = new Gemini(store);

        sv = new ScrollView(this);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 18);
        root.setPadding(p, p * 2, p, p);
        sv.addView(root);

        root.addView(Ui.text(this, isRead() ? "📖 Okuma — 10 dk" : "🎧 Dinleme — 10 dk", 23, Ui.TEXT, true));
        timer = Ui.text(this, "", 15, Ui.ACCENT, true);
        root.addView(timer, Ui.matchWrap(this, 4));
        scoreTv = Ui.text(this, "", 14, Ui.TEXT, true);
        root.addView(scoreTv, Ui.matchWrap(this, 2));
        content = Ui.column(this);
        root.addView(content, Ui.matchWrap(this, 8));

        LinearLayout outer = Ui.column(this);
        outer.setBackgroundColor(Ui.BG);
        outer.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        buildPanel();
        outer.addView(panel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        setContentView(outer);

        tts = new TextToSpeech(this, st -> {
            if (st != TextToSpeech.SUCCESS) return;
            Locale loc = store.accentLocale();
            int r = tts.setLanguage(loc);
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { loc = Locale.US; tts.setLanguage(loc); }
            tts.setSpeechRate(store.speed());
            pickVoices(loc);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { if (id.startsWith("L")) ui.post(() -> nextLine()); }
                @Override public void onError(String id) { if (id.startsWith("L")) ui.post(() -> nextLine()); }
            });
            ttsReady = true;
        });

        load(false);
    }

    private boolean isRead() { return Store.READ.equals(mode); }

    // ================================================================ Süre

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            int sec = store.seconds(Store.today(), mode)
                    + (countingSince == 0 ? 0 : (int) ((System.currentTimeMillis() - countingSince) / 1000));
            int goal = Store.goalSeconds(mode);
            if (sec >= goal) {
                timer.setText("✅ Bugünkü 10 dakika tamam! (" + sec / 60 + " dk)");
                timer.setTextColor(Ui.GREEN);
                if (!doneToastShown) {
                    doneToastShown = true;
                    Toast.makeText(StudyActivity.this, "10 dakika tamam 🎉", Toast.LENGTH_LONG).show();
                }
            } else {
                int left = goal - sec;
                timer.setText(String.format(Locale.US, "⏱ Kalan süre: %d:%02d", left / 60, left % 60));
            }
            Ui.keepScreenOn(StudyActivity.this, playing, lastTouch);
            ui.postDelayed(this, 1000);
        }
    };

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        lastTouch = System.currentTimeMillis();
    }

    private void startClock() {
        if (onScreen && contentReady && countingSince == 0) countingSince = System.currentTimeMillis();
    }

    private void stopClock() {
        if (countingSince == 0) return;
        store.addSeconds(mode, (int) ((System.currentTimeMillis() - countingSince) / 1000));
        countingSince = 0;
    }

    @Override protected void onResume() {
        super.onResume();
        onScreen = true;
        startClock();
        doneToastShown = store.partDone(Store.today(), mode);
        ui.post(tick);
    }

    @Override protected void onPause() {
        stopClock();
        onScreen = false;
        ui.removeCallbacks(tick);
        stopPlaying();
        super.onPause();
    }

    private void updateScore() {
        scoreTv.setText(answered == 0 ? "" : "Doğru: " + correct + " / " + answered);
    }

    // ================================================================ İçerik üretimi

    private void load(boolean fresh) {
        if (fresh) extra++;
        stopClock();
        contentReady = false;
        stopPlaying();
        hidePanel();
        resetTexts();
        correct = 0; answered = 0;
        updateScore();
        String key = "long_" + mode + "_" + Store.today() + "_" + extra;
        content.removeAllViews();
        String cached = store.cache(key);
        if (cached != null) {
            try { show(new JSONObject(cached)); prepareSpare(); return; } catch (Exception ignored) { }
        }
        content.addView(Ui.text(this, "⏳ Bugünün " + (isRead() ? "metni" : "dinlemesi") + " hazırlanıyor… (30–60 sn)", 15, Ui.MUTED, false));

        final String sys = prompt(dayNumber() + extra * 7);
        bg.execute(() -> {
            try {
                JSONObject j = create(ai, sys);
                store.putCache(key, j.toString());
                ui.post(() -> {
                    if (isFinishing() || isDestroyed()) return;   // ekrandan çıkıldı; metin önbellekte duruyor
                    content.removeAllViews(); show(j); prepareSpare();
                });
            } catch (Exception e) {
                if (bg.isShutdown()) return;   // ekrandan çıkıldı: yedeği boşuna harcama
                final JSONObject spare = takeSpare();
                if (spare != null) store.putCache(key, spare.toString());
                ui.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    content.removeAllViews();
                    if (spare != null) {
                        content.addView(Ui.text(this, "📦 Yeni metin şu an alınamadı; senin için saklanan yedek metin açıldı.", 14, Ui.AMBER, false));
                        show(spare);
                        return;
                    }
                    String msg = e instanceof org.json.JSONException
                            ? "Metin yarım/bozuk geldi. \"Tekrar dene\"ye bas." : e.getMessage();
                    content.addView(Ui.text(this, "⚠️ " + msg, 14, Ui.AMBER, false));
                    Button retry = Ui.button(this, "Tekrar dene", Ui.ACCENT);
                    retry.setOnClickListener(v -> { if (fresh) extra--; load(fresh); });
                    content.addView(retry, Ui.matchWrap(this, 10));
                });
            }
        });
    }

    private static int dayNumber() { return Calendar.getInstance().get(Calendar.DAY_OF_YEAR); }

    /** Yapay zekâdan yeni bir metin alır; eksik veya bozuk cevapta JSONException atar. */
    private JSONObject create(Gemini g, String system) throws Exception {
        JSONArray c = new JSONArray().put(Gemini.msg("user", "Create today's set."));
        String out = g.generate(system, c, true, 0.9).trim();
        if (out.startsWith("```")) out = out.replaceFirst("^```(json)?", "").replaceAll("```\\s*$", "").trim();
        JSONObject j = new JSONObject(out);
        if (j.getJSONArray(isRead() ? "paragraphs" : "lines").length() == 0) throw new org.json.JSONException("empty");
        return j;
    }

    private JSONObject takeSpare() {
        String s = store.takeSpare(mode);
        if (s == null) return null;
        try { return new JSONObject(s); } catch (org.json.JSONException e) { return null; }
    }

    /** Elde yedek metin yoksa arka planda bir tane hazırlar. Olmazsa sessizce vazgeçer; sonraki açılışta yeniden denenir. */
    private void prepareSpare() {
        if (spareAsked || store.hasSpare(mode)) return;
        spareAsked = true;
        final String sys = prompt(dayNumber() + 3);
        spareBg.execute(() -> {
            try { store.putSpare(mode, create(new Gemini(store), sys).toString()); }
            catch (Exception ignored) { }
        });
    }

    /** Verilen gün numarasına göre konusu ve türü değişen metin talimatı. */
    private String prompt(int day) {
        String topic = ACADEMIC[(day * 7 + (isRead() ? 0 : 9)) % ACADEMIC.length];
        String sentence = "{\"en\": one English sentence, \"tr\": its natural Turkish translation}";
        String system;
        if (isRead()) {
            system = "You write daily reading practice for a Turkish adult at C1 level who is improving their English to TOEFL iBT standard. "
                    + "Write ONE engaging, original academic text of about 1000 words (950-1050) on a topic in " + topic + ", "
                    + "in the style of TOEFL academic reading: like an introductory university textbook or a quality science magazine; clear structure, "
                    + "a main idea developed with explanations, evidence, examples and contrasting views; academic vocabulary and linking words, but readable. "
                    + "No questions. Do not write about current news or real living people. "
                    + "Return JSON: {\"title\": string, \"paragraphs\": [7-9 paragraphs; each paragraph is an array of sentence objects " + sentence + "], "
                    + "\"vocab\": [8 objects {\"word\": a useful academic word or expression from the text, \"meaning_tr\": short Turkish meaning, \"example\": a new short English example sentence}]}";
        } else {
            boolean lecture = day % 2 == 0;
            String line = "{\"speaker\": \"A\" or \"B\", \"en\": one spoken sentence, \"tr\": its natural Turkish translation}";
            String kind = lecture
                    ? "a university lecture on a topic in " + topic + ": a professor (speaker A) explains the topic in a natural spoken style, "
                      + "and now and then a student (speaker B) asks a question or makes a comment and the professor answers"
                    : "an academic discussion between two university students (A and B) who are preparing for a class on a topic in " + topic
                      + ": they explain ideas to each other, give examples, disagree and joke a little";
            system = "You write daily listening practice for a Turkish adult at C1 level who is improving their English to TOEFL iBT standard. "
                    + "Write " + kind + ". It must be about 1400 words in total (about 10 minutes of audio), 70-100 lines, one or two sentences per line, "
                    + "in natural spoken English with contractions, fillers, signposting (so, now, let's turn to...), and academic vocabulary explained in context. "
                    + "No questions, no stage directions, no names in the lines, no current news or real living people. "
                    + "Return JSON: {\"title\": string, \"lines\": [" + line + "], "
                    + "\"vocab\": [6 objects {\"word\": a useful word or expression heard in the audio, \"meaning_tr\": short Turkish meaning, \"example\": a new short English example sentence}]}";
        }
        return system.replace("\\\"", "\"");
    }

    private void show(JSONObject j) {
        content.addView(Ui.text(this, j.optString("title"), 21, Ui.TEXT, true), Ui.matchWrap(this, 6));
        if (isRead()) {
            content.addView(Ui.text(this, "Bilmediğin kelimeye dokun: kelimenin ve cümlenin Türkçesi altta çıkar. Önce anlamı bağlamdan tahmin etmeye çalış.", 13, Ui.MUTED, false), Ui.matchWrap(this, 4));
            LinearLayout box = Ui.column(this);
            JSONArray paras = j.optJSONArray("paragraphs");
            if (paras != null) for (int i = 0; i < paras.length(); i++) {
                TextView t = sentenceText(paras.optJSONArray(i), Ui.TEXT, "", 18);
                t.setLineSpacing(0, 1.4f);
                box.addView(t, Ui.matchWrap(this, i == 0 ? 0 : 14));
            }
            content.addView(Ui.card(this, box), Ui.matchWrap(this, 10));
        } else {
            content.addView(Ui.text(this, "▶️ ile başlat. Metni takip et — okunan satır mavi yanar. Kelimeye dokununca dinleme durur, Türkçesi altta çıkar; \"Bu satırdan devam et\" ile kaldığın yerden sürer.", 13, Ui.MUTED, false), Ui.matchWrap(this, 4));
            LinearLayout box = Ui.column(this);
            addAudioBlock(box, j.optJSONArray("lines"), true);
            content.addView(Ui.card(this, box), Ui.matchWrap(this, 10));
        }
        showVocab(j.optJSONArray("vocab"));
        Button more = Ui.button(this, isRead() ? "➕ Yeni metin (süre dolmadıysa)" : "➕ Yeni dinleme (süre dolmadıysa)", Ui.CARD);
        more.setOnClickListener(v -> { load(true); sv.scrollTo(0, 0); });
        content.addView(more, Ui.matchWrap(this, 22));
        contentReady = true;
        startClock();
    }

    private void showVocab(JSONArray v) {
        if (v == null || v.length() == 0) return;
        content.addView(Ui.text(this, "🔤 Önemli ifadeler", 17, Ui.TEXT, true), Ui.matchWrap(this, 18));
        for (int i = 0; i < v.length(); i++) {
            JSONObject o = v.optJSONObject(i);
            if (o == null) continue;
            final String w = o.optString("word"), m = o.optString("meaning_tr");
            LinearLayout c = Ui.column(this);
            c.addView(Ui.text(this, w + "  —  " + m, 16, Ui.TEXT, true));
            c.addView(Ui.text(this, o.optString("example"), 14, Ui.MUTED, false));
            Button add = small("🔊 Dinle  •  + Deftere ekle");
            add.setOnClickListener(x -> {
                say(w);
                Toast.makeText(this, store.addPhrase(w, m) ? "Deftere eklendi" : "Zaten defterde", Toast.LENGTH_SHORT).show();
            });
            c.addView(add, Ui.matchWrap(this, 4));
            content.addView(Ui.card(this, c), Ui.matchWrap(this, 8));
        }
    }

    // ---- Ses blokları (her biri kendi ▶️ düğmesiyle) ----
    private static class Block {
        JSONArray lines;
        final List<TextView> tvs = new ArrayList<>();
        final List<Integer> sentIdx = new ArrayList<>();
        Button play;
    }

    private final List<Block> blocks = new ArrayList<>();
    private final List<int[]> sentToLine = new ArrayList<>();   // sents indeksi → {blok, satır} (yoksa null)
    private Block curBlock;
    private int lineIndex = 0;
    private boolean playing = false;
    private TextView litTv;
    private Voice voiceA, voiceB;

    private void addAudioBlock(LinearLayout parent, JSONArray lines, boolean showSpeaker) {
        final Block bk = new Block();
        bk.lines = lines == null ? new JSONArray() : lines;
        int bi = blocks.size();
        blocks.add(bk);

        LinearLayout r = Ui.row(this);
        bk.play = Ui.button(this, "▶️ Dinle", Ui.ACCENT);
        bk.play.setOnClickListener(v -> {
            if (playing && curBlock == bk) stopPlaying();
            else { stopPlaying(); curBlock = bk; if (lineIndex >= bk.lines.length()) lineIndex = 0; startPlaying(); }
        });
        Button restart = Ui.button(this, "⏮", Ui.CARD);
        restart.setOnClickListener(v -> { stopPlaying(); curBlock = bk; lineIndex = 0; startPlaying(); });
        r.addView(bk.play, new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 52));
        lp.leftMargin = Ui.dp(this, 8);
        r.addView(restart, lp);
        parent.addView(r, Ui.matchWrap(this, 8));

        for (int i = 0; i < bk.lines.length(); i++) {
            JSONObject l = bk.lines.optJSONObject(i);
            if (l == null) l = new JSONObject();
            String sp = l.optString("speaker", "A");
            int color = "B".equals(sp) ? 0xFFBFDBFE : Ui.TEXT;
            JSONArray one = new JSONArray().put(l);
            int si = sents.size();
            TextView tv = sentenceText(one, color, showSpeaker ? sp + ":  " : "", 17);
            int pad = Ui.dp(this, 5);
            tv.setPadding(pad, pad, pad, pad);
            while (sentToLine.size() < sents.size()) sentToLine.add(null);
            for (int k = si; k < sents.size(); k++) sentToLine.set(k, new int[]{bi, i});
            bk.tvs.add(tv);
            parent.addView(tv, Ui.matchWrap(this, 2));
        }
    }

    private void pickVoices(Locale loc) {
        try {
            List<Voice> same = new ArrayList<>();
            for (Voice v : tts.getVoices())
                if (v.getLocale() != null && loc.getLanguage().equals(v.getLocale().getLanguage())
                        && loc.getCountry().equals(v.getLocale().getCountry()) && !v.isNetworkConnectionRequired())
                    same.add(v);
            if (same.size() >= 2) { voiceA = same.get(0); voiceB = same.get(same.size() - 1); }
        } catch (Exception ignored) { }
    }

    private void startPlaying() {
        if (!ttsReady || curBlock == null || curBlock.lines.length() == 0) return;
        if (lineIndex >= curBlock.lines.length()) lineIndex = 0;
        playing = true;
        curBlock.play.setText("⏸ Durdur");
        speakLine();
    }

    private void speakLine() {
        JSONObject l = curBlock.lines.optJSONObject(lineIndex);
        if (l == null) { nextLine(); return; }
        light(curBlock.tvs.get(lineIndex));
        boolean a = !"B".equals(l.optString("speaker", "A"));
        if (voiceA != null && voiceB != null) { tts.setVoice(a ? voiceA : voiceB); tts.setPitch(1.0f); }
        else tts.setPitch(a ? 1.0f : 0.8f);
        tts.speak(l.optString("en", l.optString("text")), TextToSpeech.QUEUE_FLUSH, null, "L" + lineIndex);
    }

    private void nextLine() {
        if (!playing || isFinishing() || curBlock == null) return;
        lineIndex++;
        if (lineIndex >= curBlock.lines.length()) {
            stopPlaying();
            lineIndex = 0;
            light(null);
            return;
        }
        ui.postDelayed(() -> { if (playing) speakLine(); }, 350);
    }

    private void stopPlaying() {
        playing = false;
        if (tts != null) tts.stop();
        if (curBlock != null && curBlock.play != null) curBlock.play.setText("▶️ Dinle");
    }

    private void light(TextView tv) {
        if (litTv != null) litTv.setBackground(null);
        litTv = tv;
        if (tv == null) return;
        tv.setBackground(Ui.round(0x403B82F6, Ui.dp(this, 8)));
        int y = 0;
        View cur = tv;
        while (cur != null && cur != sv) {
            y += cur.getTop();
            cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
        }
        int top = sv.getScrollY(), h = sv.getHeight();
        if (y < top + Ui.dp(this, 40) || y > top + h - Ui.dp(this, 120))
            sv.smoothScrollTo(0, Math.max(0, y - Ui.dp(this, 160)));
    }

    // ================================================================ Kelimeye dokununca çeviri

    private static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z'’-]*");
    private final List<String[]> sents = new ArrayList<>();     // {en, tr}
    private final List<TextView> sentTv = new ArrayList<>();
    private final List<int[]> sentRange = new ArrayList<>();
    private final HashMap<String, String> wordCache = new HashMap<>();
    private LinearLayout panel;
    private TextView panelWord, panelSentence;
    private Button panelPlay;
    private String panelPhrase = "", panelMeaning = "";
    private int panelToken = 0, panelSent = -1;
    private Object hlSpan;
    private Spannable hlText;

    private void resetTexts() {
        sents.clear(); sentTv.clear(); sentRange.clear();
        blocks.clear(); sentToLine.clear();
        curBlock = null; lineIndex = 0; litTv = null;
    }

    /** Cümle dizisini ({en,tr}) tek bir dokunulabilir metne çevirir. */
    private TextView sentenceText(JSONArray arr, int color, String prefix, float size) {
        TextView tv = Ui.text(this, "", size, color, false);
        SpannableStringBuilder sb = new SpannableStringBuilder(prefix);
        if (arr != null) for (int k = 0; k < arr.length(); k++) {
            JSONObject o = arr.optJSONObject(k);
            if (o == null) continue;
            String en = o.optString("en", o.optString("text", "")).trim();
            int si = sents.size();
            sents.add(new String[]{en, o.optString("tr")});
            sentTv.add(tv);
            int start = sb.length();
            sb.append(en);
            sentRange.add(new int[]{start, sb.length()});
            Matcher m = WORD.matcher(en);
            while (m.find())
                sb.setSpan(new WordSpan(m.group(), si, color), start + m.start(), start + m.end(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(" ");
        }
        tv.setText(sb, TextView.BufferType.SPANNABLE);
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        tv.setHighlightColor(Color.TRANSPARENT);
        tv.setLineSpacing(0, 1.3f);
        return tv;
    }

    private class WordSpan extends ClickableSpan {
        final String word; final int si, color;
        WordSpan(String w, int s, int c) { word = w; si = s; color = c; }
        @Override public void onClick(View v) { onWordTap(word, si); }
        @Override public void updateDrawState(TextPaint ds) { ds.setColor(color); ds.setUnderlineText(false); }
    }

    private void buildPanel() {
        panel = Ui.column(this);
        panel.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 16)));
        int p = Ui.dp(this, 14);
        panel.setPadding(p, p, p, p);
        panelWord = Ui.text(this, "", 18, Ui.ACCENT, true);
        panelSentence = Ui.text(this, "", 15, Ui.TEXT, false);
        panel.addView(panelWord);
        panel.addView(panelSentence, Ui.matchWrap(this, 6));
        LinearLayout r = Ui.row(this);
        Button sw = small("🔊 Kelime"), ss = small("🔊 Cümle"), add = small("+ Deftere"), close = small("✕");
        sw.setOnClickListener(v -> say(panelPhrase));
        ss.setOnClickListener(v -> { if (panelSent >= 0 && panelSent < sents.size()) say(sents.get(panelSent)[0]); });
        add.setOnClickListener(v -> {
            if (panelMeaning.isEmpty()) return;
            Toast.makeText(this, store.addPhrase(panelPhrase, panelMeaning) ? "Deftere eklendi" : "Zaten defterde", Toast.LENGTH_SHORT).show();
        });
        close.setOnClickListener(v -> hidePanel());
        for (Button bt : new Button[]{sw, ss, add}) r.addView(bt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(close);
        panel.addView(r, Ui.matchWrap(this, 8));
        panelPlay = small("▶️ Bu satırdan devam et");
        panelPlay.setOnClickListener(v -> {
            int[] bl = panelSent >= 0 && panelSent < sentToLine.size() ? sentToLine.get(panelSent) : null;
            if (bl == null) return;
            stopPlaying();
            curBlock = blocks.get(bl[0]);
            lineIndex = bl[1];
            hidePanel();
            startPlaying();
        });
        panel.addView(panelPlay, Ui.matchWrap(this, 4));
        panel.setVisibility(View.GONE);
    }

    private Button small(String t) {
        Button b = Ui.button(this, t, Ui.BG);
        b.setTextSize(13);
        b.setTextColor(Ui.ACCENT);
        return b;
    }

    private void say(String t) {
        if (tts == null || t.isEmpty()) return;
        stopPlaying();
        tts.setPitch(1.0f);
        if (voiceA != null) tts.setVoice(voiceA);
        tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "w");
    }

    private void hidePanel() {
        if (panel != null) panel.setVisibility(View.GONE);
        if (hlText != null && hlSpan != null) hlText.removeSpan(hlSpan);
        hlText = null; hlSpan = null;
    }

    private void onWordTap(String word, int si) {
        if (playing) stopPlaying();
        if (hlText != null && hlSpan != null) hlText.removeSpan(hlSpan);
        int[] rg = sentRange.get(si);
        hlText = (Spannable) sentTv.get(si).getText();
        hlSpan = new BackgroundColorSpan(0x553B82F6);
        hlText.setSpan(hlSpan, rg[0], rg[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        final String en = sents.get(si)[0];
        String tr = sents.get(si)[1];
        panelSent = si;
        panelPlay.setVisibility(si < sentToLine.size() && sentToLine.get(si) != null ? View.VISIBLE : View.GONE);
        panel.setVisibility(View.VISIBLE);
        panelSentence.setText("🇹🇷 " + (tr.isEmpty() ? "(çeviri yok)" : tr));
        panelPhrase = word;
        panelMeaning = "";
        final int token = ++panelToken;
        final String key = word.toLowerCase(Locale.US) + "|" + en.hashCode();
        String cached = wordCache.get(key);
        if (cached != null) { setWordLine(cached); return; }
        panelWord.setText(word + "  —  …");
        final String sys = "You are an English-Turkish dictionary for a C1 learner. Give the Turkish meaning of the English word AS USED in the given sentence. "
                + "If the word is part of a phrasal verb or idiom in that sentence, give the whole expression instead. "
                + "Reply with exactly one line: <English word or expression (base form)> — <short Turkish meaning, 1-6 words>. Nothing else.";
        bg.execute(() -> {
            String line;
            try {
                JSONArray c = new JSONArray().put(Gemini.msg("user", "Word: " + word + "\nSentence: " + en));
                line = ai.generate(sys, c, false, 0.2).split("\n")[0].trim();
                final String l0 = line;
                ui.post(() -> wordCache.put(key, l0));
            } catch (Exception e) {
                line = word + " — (anlam alınamadı, tekrar dokun)";
            }
            final String l = line;
            ui.post(() -> { if (token == panelToken) setWordLine(l); });
        });
    }

    private void setWordLine(String line) {
        panelWord.setText(line);
        String[] parts = line.split("\\s+[—–-]\\s+", 2);
        if (parts.length == 2 && !line.contains("anlam alınamadı")) {
            panelPhrase = parts[0].trim();
            panelMeaning = parts[1].trim();
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        bg.shutdownNow();
        spareBg.shutdown();   // başlamış yedek hazırlığı tamamlanabilsin
        super.onDestroy();
    }
}
