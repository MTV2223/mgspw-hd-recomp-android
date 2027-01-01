package com.mgshd.recomp;

import android.content.Context;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The start screen: the radar on the left, what the player can do on the right. */
public final class LauncherView extends FrameLayout {
  /** A setting with its current value. */
  static final class Row {
    final View view;
    final TextView value;

    Row(View view, TextView value) {
      this.view = view;
      this.value = value;
    }

    void set(String text) {
      value.setText(text);
    }
  }

  private final LinearLayout actions, live;
  final TextView play, version;
  private final TextView note, title, subtitle;
  private final View background;
  private ArtView art;
  private ClipDrawable progress;
  private boolean progressShown;

  /** @param background The moving picture behind the title. */
  public LauncherView(Context context, String game, View background) {
    super(context);
    this.background = background;
    setBackground(new GradientDrawable(
        GradientDrawable.Orientation.TL_BR, new int[] {Look.GLOW, Look.HULL, Look.ABYSS}));

    LinearLayout columns = new LinearLayout(context);
    columns.setPadding(0, 0, Look.dp(getContext(), 28), 0);
    columns.setBaselineAligned(false);
    addView(columns, new LayoutParams(-1, -1));

    LinearLayout name = new LinearLayout(context);
    name.setOrientation(LinearLayout.VERTICAL);
    name.setGravity(Gravity.BOTTOM);
    name.setPadding(Look.dp(getContext(), 36), 0, Look.dp(getContext(), 12), Look.dp(getContext(), 26));
    FrameLayout left = new FrameLayout(context);
    left.addView(background, new LayoutParams(-1, -1));
    left.addView(name, new LayoutParams(-1, -1));
    LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -1, 1);
    half.rightMargin = Look.dp(getContext(), 14);
    columns.addView(left, half);

    title = Look.text(getContext(), game, 76, Look.FOAM, 900);
    title.setIncludeFontPadding(false);
    title.setLetterSpacing(-0.03f);
    name.addView(title);
    subtitle = Look.text(getContext(), "HD Recomp", 24, Look.SIGNAL, 500);
    subtitle.setIncludeFontPadding(false);
    name.addView(subtitle);
    version = Look.text(getContext(), "", 13, Look.MIST, 400);
    version.setPadding(0, Look.dp(getContext(), 8), 0, 0);
    name.addView(version);

    ScrollView scroll = new ScrollView(context);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setClipToPadding(false);
    scroll.setPadding(0, Look.dp(getContext(), 20), 0, Look.dp(getContext(), 20));
    columns.addView(scroll, new LinearLayout.LayoutParams(Look.dp(getContext(), 372), -1));
    actions = new LinearLayout(context);
    actions.setOrientation(LinearLayout.VERTICAL);
    actions.setGravity(Gravity.CENTER_VERTICAL);
    scroll.addView(actions, new ScrollView.LayoutParams(-1, -2));

    live = new LinearLayout(context);
    live.setOrientation(LinearLayout.VERTICAL);
    actions.addView(live, new LinearLayout.LayoutParams(-1, -2));

    play = Look.text(getContext(), "Play", 22, Look.ABYSS, 800);
    play.setGravity(Gravity.CENTER_VERTICAL);
    play.setPadding(Look.dp(getContext(), 18), 0, Look.dp(getContext(), 18), 0);
    play.setBackground(Look.states(Look.shape(Look.SIGNAL, 0, 0), Look.shape(Look.FOAM, 0, 0)));
    Look.clickable(play);
    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, Look.dp(getContext(), 58));
    size.bottomMargin = Look.dp(getContext(), 10);
    actions.addView(play, size);
    note = Look.text(getContext(), "", 14, Look.MIST, 400);
    note.setPadding(Look.dp(getContext(), 18), 0, Look.dp(getContext(), 18), Look.dp(getContext(), 10));
    note.setVisibility(GONE);
    actions.addView(note);
  }

  /** Shows the game's own picture instead of the drawn background, or that again if null. */
  void setPicture(android.graphics.Bitmap picture, Art place) {
    if (art != null) {
      removeView(art);
      art = null;
    }
    background.setVisibility(picture == null ? VISIBLE : INVISIBLE);
    title.setVisibility(picture != null && place.named ? GONE : VISIBLE);
    if (picture != null) {
      art = new ArtView(getContext(), picture, place, Look.dp(getContext(), 372 + 28 + 14));
      addView(art, 0, new LayoutParams(-1, -1));
    }
  }

  /** Removes all messages. */
  void clearLive() {
    live.removeAllViews();
  }

  /** Adds a message over the main button. */
  void addLive(String title, String text, Runnable action) {
    LinearLayout box = new LinearLayout(getContext());
    box.setOrientation(LinearLayout.VERTICAL);
    int side = Look.dp(getContext(), 18), edge = Look.dp(getContext(), 10);
    box.setPadding(side, edge, side, edge);
    box.setBackground(Look.states(Look.shape(Look.HULL, Look.STEEL, 1), Look.shape(Look.HULL, Look.SIGNAL, 2)));
    if (!title.isEmpty()) {
      box.addView(Look.text(getContext(), title, 16, Look.SIGNAL, 700));
    }
    if (!text.isEmpty()) {
      TextView body = Look.text(getContext(), text, 14, Look.FOAM, 400);
      body.setMaxLines(3);
      body.setEllipsize(TextUtils.TruncateAt.END);
      box.addView(body);
    }
    Look.clickable(box);
    box.setOnClickListener(view -> action.run());
    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
    size.bottomMargin = edge;
    live.addView(box, size);
  }

  /** Sets the main button, a line under it or null, and how much of the button is filled. */
  void setPlay(String label, String text, float filled) {
    play.setText(label);
    note.setText(text);
    note.setVisibility(text == null ? GONE : VISIBLE);
    boolean partly = filled < 1;
    play.setTextColor(partly ? Look.FOAM : Look.ABYSS);
    if (partly != progressShown) {
      progressShown = partly;
      progress = new ClipDrawable(Look.shape(Look.STEEL, 0, 0), Gravity.START, ClipDrawable.HORIZONTAL);
      play.setBackground(partly
          ? new LayerDrawable(new Drawable[] {Look.shape(Look.HULL, Look.SIGNAL, 2), progress})
          : Look.states(Look.shape(Look.SIGNAL, 0, 0), Look.shape(Look.FOAM, 0, 0)));
    }
    if (partly) {
      progress.setLevel(Math.round(filled * 10000));
    }
  }

  /** Adds a line with a name and a value. */
  Row addRow(String label, Runnable action) {
    LinearLayout row = new LinearLayout(getContext());
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(Look.dp(getContext(), 18), 0, Look.dp(getContext(), 18), 0);
    row.setBackground(Look.states(Look.line(getContext()), Look.focused(getContext())));
    TextView name = Look.text(getContext(), label, 16, Look.FOAM, 500);
    row.addView(name, new LinearLayout.LayoutParams(-2, -2));
    TextView value = Look.text(getContext(), "", 15, Look.MIST, 400);
    value.setGravity(Gravity.END);
    value.setMaxLines(1);
    value.setEllipsize(TextUtils.TruncateAt.END);
    value.setPadding(Look.dp(getContext(), 20), 0, 0, 0);
    row.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
    Look.clickable(row);
    row.setOnClickListener(view -> action.run());
    actions.addView(row, new LinearLayout.LayoutParams(-1, Look.dp(getContext(), 46)));
    return new Row(row, value);
  }

  /** Adds a line that opens and closes a text under it. */
  Row addFold(String label, String value, CharSequence text) {
    TextView body = Look.text(getContext(), "", 14, Look.MIST, 400);
    body.setText(text);
    body.setLineSpacing(Look.dp(getContext(), 2), 1);
    body.setPadding(Look.dp(getContext(), 18), Look.dp(getContext(), 10), Look.dp(getContext(), 18),
        Look.dp(getContext(), 12));
    body.setVisibility(GONE);
    Row[] row = new Row[1];
    row[0] = addRow(label, () -> {
      boolean open = body.getVisibility() == GONE;
      body.setVisibility(open ? VISIBLE : GONE);
      row[0].set(value + (open ? "  \u25B2" : "  \u25BC"));
      row[0].view.setContentDescription(label + (open ? ", open" : ", closed"));
    });
    row[0].set(value + "  \u25BC");
    row[0].view.setContentDescription(label + ", closed");
    actions.addView(body, new LinearLayout.LayoutParams(-1, -2));
    return row[0];
  }

  /** Adds a small title over the lines that follow. */
  void addHeading(String text) {
    TextView heading = Look.text(getContext(), text, 14, Look.SIGNAL, 600);
    heading.setPadding(Look.dp(getContext(), 18), Look.dp(getContext(), 18), Look.dp(getContext(), 18),
        Look.dp(getContext(), 4));
    actions.addView(heading, new LinearLayout.LayoutParams(-1, -2));
  }

  /** Adds the quiet actions side by side at the end. */
  void addFooter(String[] labels, Runnable[] runs) {
    LinearLayout footer = new LinearLayout(getContext());
    for (int i = 0; i < labels.length; ++i) {
      TextView item = Look.text(getContext(), labels[i], 14, Look.MIST, 500);
      item.setGravity(Gravity.CENTER_VERTICAL);
      item.setPadding(Look.dp(getContext(), 18), 0, Look.dp(getContext(), 18), 0);
      item.setBackground(Look.states(new GradientDrawable(), Look.focused(getContext())));
      Look.clickable(item);
      Runnable run = runs[i];
      item.setOnClickListener(view -> run.run());
      footer.addView(item, new LinearLayout.LayoutParams(-2, Look.dp(getContext(), 44)));
    }
    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
    size.topMargin = Look.dp(getContext(), 6);
    actions.addView(footer, size);
  }
}
