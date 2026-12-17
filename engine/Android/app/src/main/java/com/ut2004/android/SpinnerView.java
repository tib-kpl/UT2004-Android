package com.ut2004.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** A turning ring. Drawn from the clock, so it moves even when the system's animations are off (a ProgressBar then stands still). */
final class SpinnerView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    SpinnerView(Context context, int color) {
        super(context);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float stroke = Math.max(3f, getWidth() / 11f);
        paint.setStrokeWidth(stroke);
        float inset = stroke / 2f + 1f;
        box.set(inset, inset, getWidth() - inset, getHeight() - inset);
        long t = SystemClock.uptimeMillis();
        float turn = (t % 1100L) / 1100f * 360f;
        // The arc grows and shrinks as it turns.
        float swing = (float) (Math.sin((t % 1600L) / 1600.0 * 2 * Math.PI) + 1) / 2f;
        float sweep = 50f + 190f * swing;
        paint.setAlpha(60);
        canvas.drawArc(box, 0, 360, false, paint);
        paint.setAlpha(255);
        canvas.drawArc(box, turn, sweep, false, paint);
        if (isShown()) postInvalidateOnAnimation();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility == View.VISIBLE) postInvalidateOnAnimation();
    }
}
