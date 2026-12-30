package io.github.techguru4lyfe.tiledroid;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.nio.ByteBuffer;

/** Shows the phone's screen and turns a finger into its touch or, in touchpad mode, its mouse. */
final class ScreenView extends View implements Choreographer.FrameCallback {
    private final Engine engine;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect dst = new Rect();
    private final int slop;
    private Bitmap bitmap;
    private ByteBuffer pixels;
    private boolean running, moved, dragging;
    private float lastX, lastY, downX, downY;
    private long lastTap;
    Runnable onFirstFrame, onDead;
    private boolean top;

    ScreenView(Context c, Engine e) {
        super(c);
        engine = e;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    Bitmap picture() { return bitmap; }

    void setRunning(boolean r) {
        if (r && !running) Choreographer.getInstance().postFrameCallback(this);
        running = r;
    }

    @Override public void doFrame(long t) {
        if (!running) return;
        int w = engine.width(), h = engine.height();
        if (w > 0 && h > 0 && w * h <= 2048 * 2048) {
            if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                pixels = ByteBuffer.allocateDirect(w * h * 4);
                place();
            }
            if (engine.frame(pixels, w, h)) {
                bitmap.copyPixelsFromBuffer(pixels);
                invalidate();
                if (onFirstFrame != null) { onFirstFrame.run(); onFirstFrame = null; }
            }
        }
        if (onDead != null && engine.started && !engine.alive()) { onDead.run(); onDead = null; }
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void place() {
        if (bitmap == null || getWidth() == 0) return;
        float s = Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
        int dw = Math.round(bitmap.getWidth() * s), dh = Math.round(bitmap.getHeight() * s), x = (getWidth() - dw) / 2, y = top ? 0 : (getHeight() - dh) / 2;
        dst.set(x, y, x + dw, y + dh);
    }

    /** Moves the picture up, to leave the rest of the height to the details. */
    void setTop(boolean t) {
        top = t;
        place();
        invalidate();
    }

    /** Free height below the picture. */
    int below() { return getHeight() - dst.bottom; }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { place(); }

    @Override protected void onDraw(Canvas c) { if (bitmap != null) c.drawBitmap(bitmap, null, dst, paint); }

    private static int scale(float v, int from, int size) { return Math.max(0, Math.min(0x7fff, (int) ((v - from) * 0x7fff / size))); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (dst.isEmpty()) return true;
        if (engine.config.pad) { pad(e); return true; }
        int x = scale(e.getX(), dst.left, dst.width()), y = scale(e.getY(), dst.top, dst.height());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: engine.down(x, y); break;
            case MotionEvent.ACTION_MOVE: engine.move(x, y); break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: engine.up(); break;
        }
        return true;
    }

    /** Slide moves the pointer, tap clicks, tap and slide drags. */
    private void pad(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x; downY = lastY = y;
                moved = false;
                dragging = e.getEventTime() - lastTap < 250;
                if (dragging) engine.click();
                break;
            case MotionEvent.ACTION_MOVE:
                if (!moved && Math.hypot(x - downX, y - downY) < slop) return;
                moved = true;
                float s = bitmap.getWidth() / (float) dst.width();
                int dx = Math.round((x - lastX) * s), dy = Math.round((y - lastY) * s);
                engine.shift(dx, dy);
                lastX += dx / s; lastY += dy / s;       // keep what rounding left over
                break;
            case MotionEvent.ACTION_UP:
                if (dragging) engine.up();
                else if (!moved) { engine.click(); postDelayed(engine::up, 60); lastTap = e.getEventTime(); }
                dragging = false;
                break;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) engine.up();
                dragging = false;
        }
    }
}
