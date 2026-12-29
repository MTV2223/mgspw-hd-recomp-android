package com.mgshd.recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * An Xbox gamepad on the screen. The sticks start where a thumb lands in their half of the screen.
 * A finger on a trigger or a shoulder can also move the stick of that side by dragging.
 */
public final class TouchPad extends View {
  /** What the game gets, as in XInput. A stick has x in the low 16 bits and y above, up positive. */
  interface Output {
    void send(int buttons, int leftTrigger, int rightTrigger, int leftStick, int rightStick);
  }

  static final int UP = 1, DOWN = 2, LEFT = 4, RIGHT = 8, START = 0x10, BACK = 0x20, L3 = 0x40,
      R3 = 0x80, LB = 0x100, RB = 0x200, A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
  /** Not of XInput, for the triggers and the quick menu. */
  private static final int LT = 1 << 16, RT = 1 << 17, MENU = 1 << 18;

  private static final class Control {
    final int bit;
    final String label;
    final int color;
    final boolean pill;
    /** The middle and half the size, in pixels. */
    float x, y, w, h;

    Control(int bit, String label, int color, boolean pill) {
      this.bit = bit;
      this.label = label;
      this.color = color;
      this.pill = pill;
    }

    /** How far a touch is outside of it, 0 if it is inside. */
    float distance(float px, float py) {
      float dx = Math.abs(px - x), dy = Math.abs(py - y);
      return pill ? (float) Math.hypot(Math.max(0, dx - w), Math.max(0, dy - h))
          : Math.max(0, (float) Math.hypot(dx, dy) - w);
    }
  }

  private static final class Stick {
    float homeX, homeY, radius, baseX, baseY, x, y;
    boolean held;

    void start(float px, float py) {
      held = true;
      baseX = px;
      baseY = py;
      x = y = 0;
    }

    void move(float px, float py) {
      float dx = (px - baseX) / radius, dy = (py - baseY) / radius, length = (float) Math.hypot(dx, dy);
      x = length > 1 ? dx / length : dx;
      y = length > 1 ? dy / length : dy;
    }

    void end() {
      held = false;
      baseX = homeX;
      baseY = homeY;
      x = y = 0;
    }

    int value() {
      return Math.round(x * 32767) & 0xFFFF | Math.round(-y * 32767) << 16;
    }
  }

  /** What a finger holds. */
  private static final class Finger {
    Control control;
    Stick stick;
    boolean cross;
    float x, y;
  }

  private final List<Control> controls = new ArrayList<>();
  private final Stick left = new Stick(), right = new Stick();
  private final SparseArray<Finger> fingers = new SparseArray<>();
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path arrow = new Path();
  private final RectF box = new RectF();
  private final Output output;
  private final Runnable openMenu;
  /** Whether the game asks something, see prompts.cpp. */
  private final BooleanSupplier question;
  private float unit = 1, crossX, crossY, crossSize;
  private int crossBits;

  public TouchPad(Context context, Output output, Runnable openMenu, BooleanSupplier question) {
    super(context);
    this.output = output;
    this.openMenu = openMenu;
    this.question = question;
    int plain = 0xFFFFFFFF;
    controls.add(new Control(LT, "LT", plain, true));
    controls.add(new Control(LB, "LB", plain, true));
    controls.add(new Control(RT, "RT", plain, true));
    controls.add(new Control(RB, "RB", plain, true));
    controls.add(new Control(BACK, "BACK", plain, true));
    controls.add(new Control(START, "START", plain, true));
    controls.add(new Control(MENU, "MENU", Look.SIGNAL, true));
    controls.add(new Control(A, "A", 0xFF7BD67B, false));
    controls.add(new Control(B, "B", 0xFFF07A7A, false));
    controls.add(new Control(X, "X", 0xFF7AB4F5, false));
    controls.add(new Control(Y, "Y", 0xFFF2D36B, false));
    controls.add(new Control(L3, "L3", plain, false));
    controls.add(new Control(R3, "R3", plain, false));
    paint.setTextAlign(Paint.Align.CENTER);
    paint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
    setContentDescription("Touch controls");
  }

  private void place(int bit, float x, float y, float halfWidth, float halfHeight) {
    for (Control control : controls) {
      if (control.bit == bit) {
        control.x = x * unit;
        control.y = y * unit;
        control.w = halfWidth * unit;
        control.h = halfHeight * unit;
      }
    }
  }

  @Override
  protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    // The height is 400 units, and the width follows the shape of the screen.
    unit = Math.min(height / 400f, width / 660f);
    float w = width / unit, h = height / unit, middle = w / 2;
    place(LT, 66, 42, 42, 22);
    place(LB, 66, 98, 42, 20);
    place(RT, w - 66, 42, 42, 22);
    place(RB, w - 66, 98, 42, 20);
    place(BACK, middle - 104, 28, 32, 14);
    place(START, middle + 104, 28, 32, 14);
    place(MENU, middle + 180, 28, 32, 14);
    float faceX = w - 108, faceY = h - 162;
    place(A, faceX, faceY + 46, 26, 26);
    place(B, faceX + 46, faceY, 26, 26);
    place(X, faceX - 46, faceY, 26, 26);
    place(Y, faceX, faceY - 46, 26, 26);
    place(L3, 44, h - 38, 20, 20);
    place(R3, w - 44, h - 38, 20, 20);
    left.homeX = 112 * unit;
    left.homeY = (h - 146) * unit;
    left.radius = 56 * unit;
    right.homeX = (w - 228) * unit;
    right.homeY = (h - 70) * unit;
    right.radius = 50 * unit;
    crossX = 228 * unit;
    crossY = (h - 70) * unit;
    crossSize = 52 * unit;
    releaseAll();
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN && question.getAsBoolean()) {
      return false;  // the finger is for the answer below, not for a stick
    }
    int index = event.getActionIndex(), id = event.getPointerId(index);
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
      case MotionEvent.ACTION_POINTER_DOWN:
        press(id, event.getX(index), event.getY(index));
        break;
      case MotionEvent.ACTION_MOVE:
        for (int i = 0; i < event.getPointerCount(); ++i) {
          drag(fingers.get(event.getPointerId(i)), event.getX(i), event.getY(i));
        }
        break;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_POINTER_UP: {
        Finger finger = fingers.get(id);
        if (finger != null && finger.stick != null) {
          finger.stick.end();
        }
        fingers.remove(id);
        if (finger != null && finger.control != null && finger.control.bit == MENU
            && finger.control.distance(event.getX(index), event.getY(index)) < 24 * unit) {
          openMenu.run();
        }
        break;
      }
      case MotionEvent.ACTION_CANCEL:
        releaseAll();
        return true;
      default:
        return true;
    }
    send();
    return true;
  }

  private void press(int id, float x, float y) {
    Finger finger = new Finger();
    finger.x = x;
    finger.y = y;
    fingers.put(id, finger);
    finger.control = nearest(x, y, 10 * unit, false);
    if (finger.control != null) {
      performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    } else if (Math.hypot(x - crossX, y - crossY) < crossSize * 1.15f) {
      finger.cross = true;
      performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    } else {
      Stick stick = x < getWidth() / 2f ? left : right;
      if (!stick.held) {
        finger.stick = stick;
        // On the drawn stick, its middle stays: a touch at the edge already tilts it.
        boolean home = Math.hypot(x - stick.homeX, y - stick.homeY) < stick.radius;
        stick.start(home ? stick.homeX : x, home ? stick.homeY : y);
      }
    }
    drag(finger, x, y);
  }

  private Control nearest(float x, float y, float most, boolean onlyFace) {
    Control best = null;
    for (Control control : controls) {
      float distance = control.distance(x, y);
      if (distance <= most && (!onlyFace || (control.bit & (A | B | X | Y)) != 0)) {
        most = distance;
        best = control;
      }
    }
    return best;
  }

  private void drag(Finger finger, float x, float y) {
    if (finger == null) {
      return;
    }
    if (finger.cross) {
      finger.x = x;
      finger.y = y;
    } else if (finger.control != null) {
      int bit = finger.control.bit;
      if ((bit & (A | B | X | Y)) != 0) {  // a thumb slides from one to the next
        Control next = nearest(x, y, 6 * unit, true);
        if (next != null && next != finger.control) {
          finger.control = next;
          performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }
      } else if ((bit & (LT | LB | RT | RB)) != 0) {
        Stick stick = (bit & (LT | LB)) != 0 ? left : right;
        if (finger.stick == null && !stick.held
            && Math.hypot(x - finger.x, y - finger.y) > 18 * unit) {
          finger.stick = stick;
          stick.start(x, y);
        }
      }
    }
    if (finger.stick != null) {
      finger.stick.move(x, y);
    }
  }

  /** Lets go of everything, as when the menu opens. */
  void releaseAll() {
    fingers.clear();
    left.end();
    right.end();
    send();
  }

  private int pressed() {
    int bits = 0;
    for (int i = 0; i < fingers.size(); ++i) {
      Finger finger = fingers.valueAt(i);
      if (finger.control != null) {
        bits |= finger.control.bit;
      }
    }
    return bits;
  }

  private void send() {
    crossBits = 0;
    for (int i = 0; i < fingers.size(); ++i) {
      Finger finger = fingers.valueAt(i);
      float dx = finger.x - crossX, dy = finger.y - crossY, length = (float) Math.hypot(dx, dy);
      if (finger.cross && length > crossSize * 0.2f) {
        // Eight directions of 45 degrees.
        crossBits |= dx > length * 0.38f ? RIGHT : dx < -length * 0.38f ? LEFT : 0;
        crossBits |= dy > length * 0.38f ? DOWN : dy < -length * 0.38f ? UP : 0;
      }
    }
    int bits = pressed();
    output.send(bits & 0xFFFF | crossBits, (bits & LT) != 0 ? 255 : 0, (bits & RT) != 0 ? 255 : 0,
        left.value(), right.value());
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    int bits = pressed();
    drawStick(canvas, left);
    drawStick(canvas, right);
    drawCross(canvas);
    for (Control control : controls) {
      boolean down = (bits & control.bit) != 0;
      box.set(control.x - control.w, control.y - control.h, control.x + control.w, control.y + control.h);
      float corner = control.pill ? Math.min(control.h, 10 * unit) : control.w;
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(down ? control.color & 0xFFFFFF | 0x99000000 : 0x40000000);
      canvas.drawRoundRect(box, corner, corner, paint);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(1.5f * unit);
      paint.setColor(control.color & 0xFFFFFF | 0x80000000);
      canvas.drawRoundRect(box, corner, corner, paint);
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(down ? 0xE6000000 : control.color & 0xFFFFFF | 0xCC000000);
      paint.setTextSize((control.label.length() > 2 ? 12 : control.pill ? 18 : control.label.length() > 1 ? 14 : 22) * unit);
      canvas.drawText(control.label, control.x, control.y - (paint.ascent() + paint.descent()) / 2, paint);
    }
  }

  private void drawStick(Canvas canvas, Stick stick) {
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(0x33000000);
    canvas.drawCircle(stick.baseX, stick.baseY, stick.radius, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(1.5f * unit);
    paint.setColor(0x66FFFFFF);
    canvas.drawCircle(stick.baseX, stick.baseY, stick.radius, paint);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(stick.held ? 0xB3FFFFFF : 0x59FFFFFF);
    canvas.drawCircle(stick.baseX + stick.x * stick.radius, stick.baseY + stick.y * stick.radius,
        stick.radius * 0.46f, paint);
  }

  private void drawCross(Canvas canvas) {
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(0x33000000);
    canvas.drawCircle(crossX, crossY, crossSize, paint);
    int[] bits = {UP, RIGHT, DOWN, LEFT};
    for (int i = 0; i < 4; ++i) {
      canvas.save();
      canvas.rotate(90 * i, crossX, crossY);
      float half = crossSize * 0.26f, top = crossY - crossSize * 0.88f;
      paint.setColor((crossBits & bits[i]) != 0 ? 0xB3FFFFFF : 0x40FFFFFF);
      box.set(crossX - half, top, crossX + half, crossY - half * 1.1f);
      canvas.drawRoundRect(box, 4 * unit, 4 * unit, paint);
      arrow.rewind();
      arrow.moveTo(crossX, top + 5 * unit);
      arrow.lineTo(crossX - 6 * unit, top + 14 * unit);
      arrow.lineTo(crossX + 6 * unit, top + 14 * unit);
      arrow.close();
      paint.setColor(0x99000000);
      canvas.drawPath(arrow, paint);
      canvas.restore();
    }
  }
}
