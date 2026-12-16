package com.callcoach.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Toast;

import java.util.Locale;

public class SettingsActivity extends Activity {

    static final float[] SPEEDS = {0.8f, 1.0f, 1.2f};
    static final String[] SPEED_NAMES = {"Yavaş", "Normal", "Hızlı"};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store s = new Store(this);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 18);
        root.setPadding(p, p * 2, p, p);
        sv.addView(root);

        root.addView(Ui.text(this, "Ayarlar", 26, Ui.TEXT, true));

        root.addView(Ui.text(this, "Gemini API anahtarı", 16, Ui.TEXT, true), Ui.matchWrap(this, 18));
        root.addView(Ui.text(this, "Ücretsiz alınır: aşağıdaki düğmeye bas → Google hesabınla gir → \"Create API key\" → anahtarı kopyala ve buraya yapıştır.", 14, Ui.MUTED, false));
        Button get = Ui.button(this, "🔑 Ücretsiz anahtar al (Google AI Studio)", Ui.CARD);
        get.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://aistudio.google.com/app/apikey"))));
        root.addView(get, Ui.matchWrap(this, 8));
        EditText key = field(s.apiKey(), "AIza…");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        root.addView(key, Ui.matchWrap(this, 8));

        root.addView(Ui.text(this, "Müşteri aksanı", 16, Ui.TEXT, true), Ui.matchWrap(this, 18));
        RadioGroup accent = new RadioGroup(this);
        for (int i = 0; i < Store.ACCENT_NAMES.length; i++) accent.addView(radio(Store.ACCENT_NAMES[i], 100 + i));
        accent.check(100 + s.accent());
        root.addView(accent);
        root.addView(Ui.text(this, "Aksan sesi telefonunda yoksa: Ayarlar → Google konuşma hizmetleri → ses verilerini yükle.", 13, Ui.MUTED, false));

        root.addView(Ui.text(this, "Konuşma hızı", 16, Ui.TEXT, true), Ui.matchWrap(this, 18));
        RadioGroup speed = new RadioGroup(this);
        speed.setOrientation(RadioGroup.HORIZONTAL);
        int cur = 1;
        for (int i = 0; i < SPEEDS.length; i++) {
            speed.addView(radio(SPEED_NAMES[i], 200 + i));
            if (Math.abs(SPEEDS[i] - s.speed()) < 0.01f) cur = i;
        }
        speed.check(200 + cur);
        root.addView(speed);

        CheckBox hide = new CheckBox(this);
        hide.setText("Müşterinin yazısını gizle (sadece dinleyerek anla)");
        hide.setTextColor(Ui.TEXT);
        hide.setChecked(s.hideText());
        root.addView(hide, Ui.matchWrap(this, 18));

        CheckBox dialog = new CheckBox(this);
        dialog.setText("Konuşmada Google ses penceresini kullan (sesin algılanmıyorsa aç)");
        dialog.setTextColor(Ui.TEXT);
        dialog.setChecked(s.useVoiceDialog());
        root.addView(dialog, Ui.matchWrap(this, 10));

        root.addView(Ui.text(this, "Model (gelişmiş — boş bırakabilirsin)", 16, Ui.TEXT, true), Ui.matchWrap(this, 18));
        EditText model = field(s.model(), Store.DEFAULT_MODEL);
        root.addView(model, Ui.matchWrap(this, 4));
        root.addView(Ui.text(this, "Google modeli kaldırırsa hata alırsın; o zaman buraya güncel model adını yaz (ör. aistudio.google.com'da görünen 'flash' model).", 13, Ui.MUTED, false));

        Button save = Ui.button(this, "Kaydet", Ui.ACCENT);
        save.setOnClickListener(v -> {
            s.save(key.getText().toString().trim(), model.getText().toString().trim(),
                    accent.getCheckedRadioButtonId() - 100,
                    SPEEDS[Math.max(0, speed.getCheckedRadioButtonId() - 200)],
                    hide.isChecked());
            s.setUseVoiceDialog(dialog.isChecked());
            Toast.makeText(this, "Kaydedildi", Toast.LENGTH_SHORT).show();
            finish();
        });
        root.addView(save, Ui.matchWrap(this, 22));

        setContentView(sv);
    }

    private EditText field(String value, String hint) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        return e;
    }

    private RadioButton radio(String label, int id) {
        RadioButton r = new RadioButton(this);
        r.setId(id);
        r.setText(label);
        r.setTextColor(Ui.TEXT);
        return r;
    }
}
