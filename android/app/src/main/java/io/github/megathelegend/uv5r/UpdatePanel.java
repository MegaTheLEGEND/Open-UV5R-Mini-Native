package io.github.megathelegend.uv5r;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** The update's drawer: it comes up from the bottom over the page, in the page's colors. */
final class UpdatePanel {
    private final Activity activity;
    private final LinearLayout box;
    private final TextView title, text;
    private final ProgressBar bar;
    private final Button first, second;

    UpdatePanel(Activity activity) {
        this.activity = activity;
        boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int surface = dark ? 0xFF1A1F1D : 0xFFFFFFFF, ink = dark ? 0xFFE2E7E4 : 0xFF18201D,
                muted = dark ? 0xFF95A19B : 0xFF59645F, fill = dark ? 0xFF272E2B : 0xFFE3E7E4,
                accent = dark ? 0xFF8CC4EA : 0xFF1D5A7E, onAccent = dark ? 0xFF0C1A24 : 0xFFFFFFFF;
        box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(18));
        GradientDrawable back = new GradientDrawable();
        back.setColor(surface);
        back.setCornerRadii(new float[] { dp(16), dp(16), dp(16), dp(16), 0, 0, 0, 0 });
        box.setBackground(back);
        box.setElevation(dp(12));
        box.setClickable(true);   // taps do not go through to the page

        title = line(18, ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        text = line(14, muted);
        bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(activity);
        second = button(fill, ink);
        first = button(accent, onAccent);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(48), 1);
        half.setMarginEnd(dp(8));
        buttons.addView(second, half);
        buttons.addView(first, new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(-1, -2);
        below.topMargin = dp(14);
        box.addView(buttons, below);

        ViewGroup root = (ViewGroup) ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
        root.addView(box, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        box.setVisibility(View.GONE);
    }

    private int dp(int n) {
        return Math.round(n * activity.getResources().getDisplayMetrics().density);
    }

    private TextView line(int sp, int color) {
        TextView v = new TextView(activity);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setPadding(0, 0, 0, dp(6));
        box.addView(v);
        return v;
    }

    private Button button(int fill, int ink) {
        Button b = new Button(activity);
        b.setAllCaps(false);
        b.setTextColor(ink);
        b.setStateListAnimator(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(10));
        b.setBackground(shape);
        return b;
    }

    /** Words and up to two buttons: the first does something and may be left out, the second puts the drawer away. */
    void show(String head, String said, String go, Runnable then, String away) {
        title.setText(head);
        text.setText(said);
        bar.setVisibility(View.GONE);
        box.setKeepScreenOn(false);
        first.setVisibility(go == null ? View.GONE : View.VISIBLE);
        first.setText(go);
        first.setOnClickListener(v -> then.run());
        second.setVisibility(away == null ? View.GONE : View.VISIBLE);
        second.setText(away);
        second.setOnClickListener(v -> hide());
        if (box.getVisibility() == View.VISIBLE) return;
        box.setVisibility(View.VISIBLE);
        box.setTranslationY(dp(320));
        box.animate().translationY(0).setDuration(250).withEndAction(null);
    }

    void progress(long done, long all, Runnable cancel) {
        bar.setVisibility(View.VISIBLE);
        bar.setProgress((int) (done * 1000 / all), true);
        text.setText(Lang.t("{0} %  of {1} MB", done * 100 / all, all >> 20));
        box.setKeepScreenOn(true);
        second.setVisibility(View.VISIBLE);
        second.setText(Lang.t("Cancel"));
        second.setOnClickListener(v -> cancel.run());
    }

    private void hide() {
        box.animate().translationY(box.getHeight()).setDuration(250).withEndAction(() -> box.setVisibility(View.GONE));
    }
}
