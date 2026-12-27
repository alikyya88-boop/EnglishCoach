package com.callcoach.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Ekranları koddan kurmak için küçük yardımcılar (koyu tema). */
public class Ui {
    public static final int BG = Color.parseColor("#111418");
    public static final int CARD = Color.parseColor("#1C2128");
    public static final int ACCENT = Color.parseColor("#3B82F6");
    public static final int GREEN = Color.parseColor("#22C55E");
    public static final int RED = Color.parseColor("#EF4444");
    public static final int AMBER = Color.parseColor("#F59E0B");
    public static final int TEXT = Color.parseColor("#E6EDF3");
    public static final int MUTED = Color.parseColor("#8B949E");

    private static final long IDLE_MS = 3 * 60 * 1000;

    /** Ses çalarken/kayıtta ya da son dokunuştan sonraki 3 dakikada ekranın kendiliğinden kapanmasını önler. */
    public static void keepScreenOn(android.app.Activity a, boolean busy, long lastTouch) {
        int flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (busy || System.currentTimeMillis() - lastTouch < IDLE_MS) a.getWindow().addFlags(flag);
        else a.getWindow().clearFlags(flag);
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static Button button(Context c, String s, int color) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setBackground(round(color, dp(c, 12)));
        b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        return b;
    }

    public static View card(Context c, View inner) {
        LinearLayout l = column(c);
        l.setBackground(round(CARD, dp(c, 14)));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        l.addView(inner);
        return l;
    }

    public static LinearLayout.LayoutParams matchWrap(Context c, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, topMarginDp);
        return lp;
    }
}
