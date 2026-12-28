package com.mgshd.recomp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** A radar of a made up deck: walls, the player, and a guard who looks around. */
final class RadarView extends View {
  /** Walls as x, y pairs in map units. They fill 83 by 100 units. */
  private static final float[][] WALLS = {
      {-10, 22, 30, 22, 30, 8, 58, 8, 58, 22, 82, 22, 82, -10},
      {-10, 56, 12, 56, 12, 40, 34, 40, 34, 56, 42, 56},
      {62, 200, 62, 74, 82, 74, 82, 56, 62, 56, 62, 60},
      {44, 26, 54, 26, 54, 36, 44, 36, 44, 26},
      {71, 200, 71, 84, 82, 84, 82, 200},
  };
  private static final float GUARD_X = 74, GUARD_Y = 31, REACH = 34, HALF_ANGLE = 27;

  private final Paint wall = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint cone = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path walls = new Path();
  private final ValueAnimator look = ValueAnimator.ofFloat(-1, 1);
  private float unit = 1, turn;

  RadarView(Context context) {
    super(context);
    wall.setStyle(Paint.Style.STROKE);
    wall.setStrokeJoin(Paint.Join.MITER);
    wall.setColor(0x66000000 | Look.SIGNAL & 0xFFFFFF);
    look.setDuration(5200);
    look.setRepeatMode(ValueAnimator.REVERSE);
    look.setRepeatCount(ValueAnimator.INFINITE);
    look.addUpdateListener(animator -> {
      turn = (float) animator.getAnimatedValue();
      invalidate();
    });
  }

  @Override
  public void onVisibilityAggregated(boolean visible) {
    super.onVisibilityAggregated(visible);
    // Stands still if the system's animations are off.
    if (visible && ValueAnimator.areAnimatorsEnabled()) {
      look.start();
    } else {
      look.cancel();
    }
  }

  @Override
  protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    unit = Math.min(height / 100f, width / 83f);
    walls.reset();
    for (float[] line : WALLS) {
      walls.moveTo(line[0] * unit, line[1] * unit);
      for (int i = 2; i < line.length; i += 2) {
        walls.lineTo(line[i] * unit, line[i + 1] * unit);
      }
    }
    wall.setStrokeWidth(Math.max(1, unit * 0.45f));
    int color = Look.SIGNAL & 0xFFFFFF;
    cone.setShader(new RadialGradient(GUARD_X * unit, GUARD_Y * unit, REACH * unit,
        new int[] {0xE6000000 | color, 0x6B000000 | color, 0x14000000 | color}, null, Shader.TileMode.CLAMP));
  }

  @Override
  protected void onDraw(Canvas canvas) {
    canvas.drawPath(walls, wall);
    float x = GUARD_X * unit, y = GUARD_Y * unit, reach = REACH * unit;
    canvas.drawArc(x - reach, y - reach, x + reach, y + reach, 176 + turn * 24 - HALF_ANGLE,
        HALF_ANGLE * 2, true, cone);
    dot.setColor(Look.SIGNAL);
    canvas.drawCircle(x, y, unit * 1.3f, dot);
    dot.setColor(Look.FOAM);
    canvas.drawCircle(54.5f * unit, 49 * unit, unit * 1.3f, dot);
  }
}
