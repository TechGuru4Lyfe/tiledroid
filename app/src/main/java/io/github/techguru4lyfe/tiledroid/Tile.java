package io.github.techguru4lyfe.tiledroid;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** A flat square block: icon on top, name and state at the bottom. It leans away from the finger. */
final class Tile extends FrameLayout {
    Tile(Context c, int colour, int icon, CharSequence name, CharSequence state, Bitmap picture) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);
        setPadding(pad, pad, pad, Math.round(9 * d));
        if (picture == null) setBackgroundColor(colour);
        else {
            BitmapDrawable b = new BitmapDrawable(getResources(), picture);
            b.setGravity(Gravity.FILL);
            b.setFilterBitmap(true);
            setBackground(new LayerDrawable(new android.graphics.drawable.Drawable[]{b, new ColorDrawable(0x99000000)}));
        }
        ImageView i = new ImageView(c);
        i.setImageResource(icon);
        i.setTranslationX(-5 * d);          // the drawing has a margin; the text below does not
        addView(i, new LayoutParams(Math.round(32 * d), Math.round(32 * d)));
        TextView t = new TextView(c);
        t.setText(state == null || state.length() == 0 ? name : name + "\n" + state);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        addView(t, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentDescription(t.getText());
        setCameraDistance(8000 * d);
        setFocusable(true);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float x = e.getX() / getWidth() * 2 - 1, y = e.getY() / getHeight() * 2 - 1;
                animate().rotationY(x * 7).rotationX(-y * 7).scaleX(.97f).scaleY(.97f).setDuration(70).start();
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().rotationX(0).rotationY(0).scaleX(1).scaleY(1).setDuration(140).start();
        }
        return super.onTouchEvent(e);
    }
}
