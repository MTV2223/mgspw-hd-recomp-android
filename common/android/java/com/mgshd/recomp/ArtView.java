package com.mgshd.recomp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** The game's picture behind the start screen. It fades out where the settings are. */
final class ArtView extends View {
  private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG), shade = new Paint();
  private final Bitmap picture;
  private final Art art;
  /** The width of the settings on the right. */
  private final int covered;
  private final RectF place = new RectF();
  private Shader side, bottom;

  ArtView(Context context, Bitmap picture, Art art, int covered) {
    super(context);
    this.picture = picture;
    this.art = art;
    this.covered = covered;
  }

  @Override
  protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    float open = Math.max(1, width - covered);
    // As large as fits the focus, but without an empty edge on the left, at the top or at the bottom.
    float x = art.focus[0], y = art.focus[1];
    float scale = Math.max(open / art.focus[2], (float) height / art.height);
    float left = Math.min(0, open / 2 - x * scale);
    float top = Math.min(0, Math.max(height - art.height * scale, height / 2f - y * scale));
    place.set(left, top, left + art.width * scale, top + art.height * scale);
    int clear = Look.ABYSS & 0xFFFFFF, dark = 0xF2000000 | clear;
    side = new LinearGradient(open * art.fade[0] / 100, 0, open * art.fade[1] / 100, 0, clear, dark, Shader.TileMode.CLAMP);
    bottom = new LinearGradient(0, height * (art.named ? 0.70f : 0.5f), 0, height, clear,
        0xE6000000 | clear, Shader.TileMode.CLAMP);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    canvas.drawColor(Look.ABYSS);
    canvas.drawBitmap(picture, null, place, paint);
    shade.setShader(side);
    canvas.drawPaint(shade);
    shade.setShader(bottom);
    canvas.drawPaint(shade);
  }
}
