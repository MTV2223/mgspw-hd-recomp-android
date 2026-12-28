package com.mgshd.recomp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** The background for a game in the wild: a contour map with a motion detector's slow ping. */
final class TerrainView extends View {
  private static final int CELLS = 72, LEVELS = 11;
  /** Hills as x, y, radius and height, in parts of the view's height. */
  private static final float[][] HILLS = {
      {0.20f, 0.18f, 0.30f, 1.0f}, {0.86f, 0.30f, 0.24f, 0.85f}, {0.58f, 0.78f, 0.34f, 0.95f},
      {0.05f, 0.92f, 0.26f, 0.7f}, {1.15f, 0.95f, 0.30f, 0.9f}, {0.52f, 0.36f, 0.16f, -0.35f},
  };
  private static final float SNAKE_X = 0.55f, SNAKE_Y = 0.42f;

  private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path thin = new Path(), thick = new Path();
  private final ValueAnimator ping = ValueAnimator.ofFloat(0, 1);
  private float reach = 0.45f;

  TerrainView(Context context) {
    super(context);
    line.setStyle(Paint.Style.STROKE);
    ring.setStyle(Paint.Style.STROKE);
    ping.setDuration(4200);
    ping.setInterpolator(new LinearInterpolator());
    ping.setRepeatCount(ValueAnimator.INFINITE);
    ping.addUpdateListener(animator -> {
      reach = (float) animator.getAnimatedValue();
      invalidate();
    });
  }

  @Override
  public void onVisibilityAggregated(boolean visible) {
    super.onVisibilityAggregated(visible);
    // Stands still if the system's animations are off.
    if (visible && ValueAnimator.areAnimatorsEnabled()) {
      ping.start();
    } else {
      ping.cancel();
    }
  }

  private static float ground(float x, float y) {
    float sum = 0.06f * (float) (Math.sin(x * 9 + y * 4) + Math.sin(y * 11 - x * 5));
    for (float[] hill : HILLS) {
      float dx = (x - hill[0]) / hill[2], dy = (y - hill[1]) / hill[2];
      sum += hill[3] * (float) Math.exp(-(dx * dx + dy * dy));
    }
    return sum;
  }

  @Override
  protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    thin.reset();
    thick.reset();
    if (width == 0 || height == 0) {
      return;
    }
    float cell = (float) height / CELLS;
    int columns = (int) Math.ceil(width / cell);
    float[][] ground = new float[CELLS + 1][columns + 1];
    for (int y = 0; y <= CELLS; ++y) {
      for (int x = 0; x <= columns; ++x) {
        ground[y][x] = ground((float) x / CELLS, (float) y / CELLS);
      }
    }
    // Each triangle that a level crosses has one piece of the line.
    for (int level = 1; level <= LEVELS; ++level) {
      Path path = level % 4 == 0 ? thick : thin;
      float at = level * 0.1f;
      for (int y = 0; y < CELLS; ++y) {
        for (int x = 0; x < columns; ++x) {
          piece(path, ground, at, cell, x, y, x + 1, y, x, y + 1);
          piece(path, ground, at, cell, x + 1, y + 1, x + 1, y, x, y + 1);
        }
      }
    }
  }

  private static void piece(Path path, float[][] ground, float at, float cell, int... corners) {
    boolean started = false;
    for (int i = 0; i < 3; ++i) {
      int ax = corners[i * 2], ay = corners[i * 2 + 1];
      int bx = corners[(i * 2 + 2) % 6], by = corners[(i * 2 + 3) % 6];
      float a = ground[ay][ax], b = ground[by][bx];
      if (a < at == b < at) {
        continue;
      }
      float part = (at - a) / (b - a);
      float x = (ax + (bx - ax) * part) * cell, y = (ay + (by - ay) * part) * cell;
      if (started) {
        path.lineTo(x, y);
      } else {
        path.moveTo(x, y);
        started = true;
      }
    }
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float unit = getHeight() / 100f;
    int color = Look.SIGNAL & 0xFFFFFF;
    line.setColor(0x33000000 | color);
    line.setStrokeWidth(Math.max(1, unit * 0.28f));
    canvas.drawPath(thin, line);
    line.setColor(0x66000000 | color);
    line.setStrokeWidth(Math.max(1, unit * 0.45f));
    canvas.drawPath(thick, line);
    float x = SNAKE_X * getHeight(), y = SNAKE_Y * getHeight();
    ring.setStrokeWidth(unit * 0.5f);
    for (int i = 0; i < 2; ++i) {
      float far = (reach + i * 0.5f) % 1;
      ring.setColor((int) (200 * (1 - far)) << 24 | color);
      canvas.drawCircle(x, y, unit * (2 + 34 * far), ring);
    }
    dot.setColor(Look.FOAM);
    canvas.drawCircle(x, y, unit * 1.3f, dot);
  }
}
