package com.mgshd.recomp;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The menu over the paused game. */
public final class PauseView extends FrameLayout {
  private final LinearLayout panel;
  private View first;

  public PauseView(Context context) {
    super(context);
    // The picture stays visible on the left and fades out under the menu.
    setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        new int[] {0x66000000 | Look.ABYSS & 0xFFFFFF, 0xCC000000 | Look.ABYSS & 0xFFFFFF,
            0xF5000000 | Look.HULL & 0xFFFFFF}));
    setClickable(true);  // touches must not reach the game
    panel = new LinearLayout(context);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setGravity(Gravity.CENTER_VERTICAL);
    panel.setPadding(0, Look.dp(context, 20), Look.dp(context, 28), Look.dp(context, 20));
    ScrollView scroll = new ScrollView(context);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.addView(panel, new ScrollView.LayoutParams(-1, -2));
    addView(scroll, new LayoutParams(Look.dp(context, 368), -1, Gravity.END));
    TextView title = Look.text(context, "Paused", 32, Look.FOAM, 900);
    title.setIncludeFontPadding(false);
    title.setPadding(Look.dp(context, 18), 0, 0, Look.dp(context, 10));
    panel.addView(title);
  }

  /** Adds a line and returns its value, which is empty at first. */
  TextView addRow(String label, Runnable action) {
    LinearLayout row = new LinearLayout(getContext());
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(Look.dp(getContext(), 18), 0, Look.dp(getContext(), 18), 0);
    row.setBackground(Look.states(Look.line(getContext()), Look.focused(getContext())));
    row.addView(Look.text(getContext(), label, 18, Look.FOAM, 600));
    TextView value = Look.text(getContext(), "", 14, Look.MIST, 400);
    value.setGravity(Gravity.END);
    row.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
    Look.clickable(row);
    row.setOnClickListener(view -> action.run());
    panel.addView(row, new LinearLayout.LayoutParams(-1, Look.dp(getContext(), 46)));
    if (first == null) {
      first = row;
    }
    return value;
  }

  void focusFirst() {
    first.setFocusableInTouchMode(true);
    first.requestFocus();
  }
}
