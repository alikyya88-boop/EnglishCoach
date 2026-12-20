package com.callcoach.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Kaydedilen kalıplar: dokun → dinle, basılı tut → sil, "Test et" → anlamını hatırla. */
public class PhrasesActivity extends Activity {
    private TextToSpeech tts;
    private LinearLayout list;
    private Store store;
    private boolean quiz = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        tts = new TextToSpeech(this, st -> {
            if (st == TextToSpeech.SUCCESS) {
                tts.setLanguage(store.accentLocale());
                tts.setSpeechRate(store.speed());
            }
        });

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 18);
        root.setPadding(p, p * 2, p, p);
        sv.addView(root);

        root.addView(Ui.text(this, "📒 Kalıp defterim", 26, Ui.TEXT, true));
        root.addView(Ui.text(this, "Dokun: dinle  •  Basılı tut: sil. Test modunda Türkçe anlam gizlenir; önce sen hatırla, sonra dokunup gör.", 14, Ui.MUTED, false));
        android.widget.Button mode = Ui.button(this, "🧠 Test modunu aç", Ui.CARD);
        mode.setOnClickListener(v -> {
            quiz = !quiz;
            mode.setText(quiz ? "📖 Normal moda dön" : "🧠 Test modunu aç");
            render();
        });
        root.addView(mode, Ui.matchWrap(this, 10));

        list = Ui.column(this);
        root.addView(list, Ui.matchWrap(this, 6));
        setContentView(sv);
        render();
    }

    private void render() {
        list.removeAllViews();
        JSONArray a = store.phrases();
        if (a.length() == 0) {
            list.addView(Ui.text(this, "Henüz kalıp yok. Okuma/Dinlemede \"+ Deftere\" ile ekleyebilirsin; Sohbette düzeltmeler ve \"Takıldım\" kalıpları kendiliğinden eklenir.", 15, Ui.MUTED, false), Ui.matchWrap(this, 12));
            return;
        }
        // En yeniler üstte
        for (int i = a.length() - 1; i >= 0; i--) {
            final int idx = i;
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            final String phrase = o.optString("phrase");
            final String meaning = o.optString("meaning");
            LinearLayout c = Ui.column(this);
            c.addView(Ui.text(this, phrase, 17, Ui.TEXT, true));
            final TextView m = Ui.text(this, quiz ? "❓ Anlamı neydi? Dokun" : meaning, 14, Ui.MUTED, false);
            c.addView(m);
            android.view.View card = Ui.card(this, c);
            card.setOnClickListener(v -> {
                tts.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "p");
                m.setText(meaning);
            });
            card.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setMessage("Bu kalıp silinsin mi?\n\n" + phrase)
                        .setPositiveButton("Sil", (d, w) -> { store.removePhrase(idx); render(); })
                        .setNegativeButton("Vazgeç", null)
                        .show();
                return true;
            });
            list.addView(card, Ui.matchWrap(this, 8));
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
