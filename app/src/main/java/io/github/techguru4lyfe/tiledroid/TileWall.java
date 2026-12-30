package io.github.techguru4lyfe.tiledroid;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Places tiles on a six-column grid of square cells with narrow gaps. */
final class TileWall extends ViewGroup {
    private static final class Cell extends LayoutParams {
        final float x, y, w, h;
        Cell(float x, float y, float w, float h) { super(WRAP_CONTENT, WRAP_CONTENT); this.x = x; this.y = y; this.w = w; this.h = h; }
    }

    private final int gap;

    TileWall(Context c, int gap) {
        super(c);
        this.gap = gap;
        setClipChildren(false);
    }

    void put(View v, float x, float y, float w, float h) { addView(v, new Cell(x, y, w, h)); }

    /** On tablets and in landscape the wall stops growing at a comfortable size. */
    private float unit(int width) { return (Math.min(width, 560 * getResources().getDisplayMetrics().density) + gap) / 6f; }

    @Override protected void onMeasure(int ws, int hs) {
        int width = MeasureSpec.getSize(ws);
        float u = unit(width), rows = 0;
        for (int i = 0; i < getChildCount(); i++) {
            Cell c = (Cell) getChildAt(i).getLayoutParams();
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(Math.round(c.w * u) - gap, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.round(c.h * u) - gap, MeasureSpec.EXACTLY));
            rows = Math.max(rows, c.y + c.h);
        }
        setMeasuredDimension(width, Math.round(rows * u) - gap);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float u = unit(r - l);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            Cell c = (Cell) v.getLayoutParams();
            int x = Math.round(c.x * u), y = Math.round(c.y * u);
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
        }
    }
}
