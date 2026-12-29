package com.mgshd.recomp;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/** Colors and parts that the start screen and the pause menu share. */
final class Look {
  /** From dark to light, SIGNAL is the accent and GLOW the bright corner of the background. */
  static int ABYSS = 0xFF030A18, HULL = 0xFF0A1C38, GLOW = 0xFF0B2A52, STEEL = 0xFF17406F,
      SIGNAL = 0xFF63B3FF, MIST = 0xFF9DBBDC, FOAM = 0xFFEAF4FF;

  static void setColors(int abyss, int hull, int glow, int steel, int signal, int mist, int foam) {
    ABYSS = abyss;
    HULL = hull;
    GLOW = glow;
    STEEL = steel;
    SIGNAL = signal;
    MIST = mist;
    FOAM = foam;
  }

  /** For the questions that the game's own part draws, see prompts.cpp. */
  static String colors() {
    StringBuilder text = new StringBuilder();
    for (int color : new int[] {ABYSS, HULL, GLOW, STEEL, SIGNAL, MIST, FOAM}) {
      text.append(text.length() > 0 ? "," : "").append(Integer.toHexString(color & 0xFFFFFF));
    }
    return text.toString();
  }

  static void clickable(View view) {
    view.setClickable(true);
    view.setFocusable(true);
    view.setDefaultFocusHighlightEnabled(false);
  }

  static int dp(Context context, float value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  static TextView text(Context context, String text, float size, int color, int weight) {
    TextView view = new TextView(context);
    view.setText(text);
    view.setTextSize(size);
    view.setTextColor(color);
    view.setTypeface(
        Typeface.create(Typeface.create("sans-serif-condensed", Typeface.NORMAL), weight, false));
    return view;
  }

  static GradientDrawable shape(int fill, int stroke, int width) {
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(fill);
    shape.setCornerRadius(4);
    if (width > 0) {
      shape.setStroke(width, stroke);
    }
    return shape;
  }

  /** A thin line under a row. */
  static Drawable line(Context context) {
    LayerDrawable line = new LayerDrawable(new Drawable[] {shape(0x4D000000 | SIGNAL & 0xFFFFFF, 0, 0)});
    line.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
    line.setLayerHeight(0, Math.max(1, dp(context, 1)));
    return line;
  }

  /** The row the gamepad is on. */
  static Drawable focused(Context context) {
    LayerDrawable row = new LayerDrawable(
        new Drawable[] {shape(STEEL, 0, 0), shape(SIGNAL, 0, 0)});
    row.setLayerGravity(1, Gravity.START | Gravity.FILL_VERTICAL);
    row.setLayerWidth(1, dp(context, 4));
    return row;
  }

  static Drawable states(Drawable normal, Drawable active) {
    StateListDrawable states = new StateListDrawable();
    states.addState(new int[] {android.R.attr.state_pressed}, active);
    states.addState(new int[] {android.R.attr.state_focused}, active);
    states.addState(new int[0], normal);
    return states;
  }

  private Look() {}
}
