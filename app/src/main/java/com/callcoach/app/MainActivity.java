package com.callcoach.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Ana ekran: hafta içi 40 dk program (Konuşma 20 + Okuma 10 + Dinleme 10), kalıp defteri, ayarlar. */
public class MainActivity extends Activity {

    private TextView progress, warn;
    private LinearLayout programBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 18);
        root.setPadding(p, p * 2, p, p);
        sv.addView(root);

        root.addView(Ui.text(this, "English Coach", 30, Ui.TEXT, true));
        root.addView(Ui.text(this, "Her hafta içi 40 dakika: konuşma, okuma, dinleme.", 15, Ui.MUTED, false));

        warn = Ui.text(this, "⚠️ Önce Ayarlar'dan ücretsiz Gemini API anahtarını gir.", 14, Ui.AMBER, true);
        root.addView(warn, Ui.matchWrap(this, 12));

        programBox = Ui.column(this);
        root.addView(programBox, Ui.matchWrap(this, 14));

        progress = Ui.text(this, "", 14, Ui.TEXT, false);
        root.addView(Ui.card(this, progress), Ui.matchWrap(this, 12));

        LinearLayout bottom = Ui.row(this);
        Button phrases = Ui.button(this, "📒 Kalıp defterim", Ui.ACCENT);
        Button settings = Ui.button(this, "⚙️ Ayarlar", Ui.CARD);
        phrases.setOnClickListener(v -> startActivity(new Intent(this, PhrasesActivity.class)));
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        l2.leftMargin = Ui.dp(this, 8);
        bottom.addView(phrases, l1);
        bottom.addView(settings, l2);
        root.addView(bottom, Ui.matchWrap(this, 18));

        TextView foot = Ui.text(this, "Sıra önerisi: önce Konuşma (kafan tazeyken), sonra Okuma, en son Dinleme.", 13, Ui.MUTED, false);
        foot.setGravity(Gravity.CENTER);
        root.addView(foot, Ui.matchWrap(this, 16));

        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Store s = new Store(this);
        progress.setText(s.progressText());
        warn.setVisibility(s.apiKey().isEmpty() ? View.VISIBLE : View.GONE);
        renderProgram(s);
    }

    private void renderProgram(Store s) {
        programBox.removeAllViews();
        LinearLayout c = Ui.column(this);
        java.util.Calendar now = java.util.Calendar.getInstance();
        String today = Store.today();
        boolean weekend = Store.weekend(now);

        c.addView(Ui.text(this, weekend ? "📅 Hafta sonu — dinlenme günü" : "📅 Bugünkü program — 40 dk", 19, Ui.TEXT, true));
        if (weekend) c.addView(Ui.text(this, "İstersen yine de çalışabilirsin; seri bozulmaz.", 13, Ui.MUTED, false));

        LinearLayout week = Ui.row(this);
        java.util.Calendar d = (java.util.Calendar) now.clone();
        d.add(java.util.Calendar.DAY_OF_MONTH, -((d.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7));
        String[] names = {"Pzt", "Sal", "Çar", "Per", "Cum"};
        for (int i = 0; i < 5; i++) {
            String key = Store.dateKey(d);
            boolean done = s.dayDone(key);
            boolean isToday = key.equals(today);
            TextView t = Ui.text(this, names[i] + "\n" + (done ? "✅" : isToday ? "⏳" : "·"), 13,
                    isToday ? Ui.TEXT : Ui.MUTED, isToday);
            t.setGravity(Gravity.CENTER);
            week.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            d.add(java.util.Calendar.DAY_OF_MONTH, 1);
        }
        c.addView(week, Ui.matchWrap(this, 10));

        addPart(c, s, today, "🗣 Konuşma", "Shadowing 7 dk + Sohbet koçu 13 dk", Store.SPEAK, 20);
        addPart(c, s, today, "📖 Okuma", "~1000 kelimelik akademik metin (TOEFL seviyesi)", Store.READ, 10);
        addPart(c, s, today, "🎧 Dinleme", "~10 dk ders/tartışma, metin eş zamanlı", Store.LISTEN, 10);

        if (s.dayDone(today))
            c.addView(Ui.text(this, "🎉 Bugünkü 40 dakika tamam. Harika iş!", 16, Ui.GREEN, true), Ui.matchWrap(this, 12));
        programBox.addView(Ui.card(this, c));
    }

    private void addPart(LinearLayout parent, Store s, String today, String title, String sub, String part, int goalMin) {
        int min = Math.min(goalMin, s.seconds(today, part) / 60);
        boolean done = s.partDone(today, part);
        LinearLayout r = Ui.row(this);
        LinearLayout txt = Ui.column(this);
        txt.addView(Ui.text(this, title + "   " + min + "/" + goalMin + " dk", 16, done ? Ui.GREEN : Ui.TEXT, true));
        txt.addView(Ui.text(this, sub, 13, Ui.MUTED, false));
        r.addView(txt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button go = Ui.button(this, done ? "✓ Tekrar" : (min > 0 ? "Devam" : "Başla"), done ? Ui.CARD : Ui.ACCENT);
        go.setTextSize(14);
        go.setOnClickListener(v -> startPart(part));
        r.addView(go);
        parent.addView(r, Ui.matchWrap(this, 12));
    }

    private void startPart(String part) {
        if (new Store(this).apiKey().isEmpty()) {
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        if (Store.SPEAK.equals(part)) {
            startActivity(new Intent(this, SpeakActivity.class));
        } else {
            Intent i = new Intent(this, StudyActivity.class);
            i.putExtra("mode", part);
            startActivity(i);
        }
    }
}
