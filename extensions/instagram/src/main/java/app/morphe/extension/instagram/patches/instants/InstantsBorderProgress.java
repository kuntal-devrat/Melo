/*
 * Copyright (C) 2026 Melo
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package app.morphe.extension.instagram.patches.instants;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Runs a light segment around the viewfinder's outline, starting at the top
 * centre of its top edge and looping, while a picked video is being prepared.
 * The outline is a rounded square matching the cutout the preview sits in.
 */
final class InstantsBorderProgress extends View {
    private static final float SEGMENT_FRACTION = 0.22f;
    private static final long CYCLE_MS = 1900L;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final Path segment = new Path();
    private final RectF arcRect = new RectF();
    private final float density;
    private PathMeasure measure;
    private float perimeter;
    private float progress;
    private ValueAnimator animator;

    InstantsBorderProgress(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        float stroke = 3f * density;

        basePaint.setStyle(Paint.Style.STROKE);
        basePaint.setStrokeWidth(1.5f * density);
        basePaint.setColor(0x55FFFFFF);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(stroke + 4f * density);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setColor(0x33FFFFFF);

        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeWidth(stroke);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);
        progressPaint.setColor(0xFFFFFFFF);

        // Lets the progress stroke cast a soft light edge.
        progressPaint.setShadowLayer(4f * density, 0f, 0f, 0xAAFFFFFF);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        outline.reset();
        if (w <= 0 || h <= 0) {
            measure = null;
            perimeter = 0f;
            return;
        }
        float pad = 4f * density;
        RectF rect = new RectF(pad, pad, w - pad, h - pad);
        float radius = Math.min(rect.width(), rect.height()) * 0.20f;
        float cx = rect.centerX();

        // Clockwise from the middle of the top edge, so the segment starts
        // exactly where the top border's centre is.
        outline.moveTo(cx, rect.top);
        outline.lineTo(rect.right - radius, rect.top);
        arc(rect.right - 2f * radius, rect.top, radius, -90f);
        outline.lineTo(rect.right, rect.bottom - radius);
        arc(rect.right - 2f * radius, rect.bottom - 2f * radius, radius, 0f);
        outline.lineTo(rect.left + radius, rect.bottom);
        arc(rect.left, rect.bottom - 2f * radius, radius, 90f);
        outline.lineTo(rect.left, rect.top + radius);
        arc(rect.left, rect.top, radius, 180f);
        outline.lineTo(cx, rect.top);

        measure = new PathMeasure(outline, false);
        perimeter = measure.getLength();
    }

    private void arc(float left, float top, float radius, float startAngle) {
        arcRect.set(left, top, left + 2f * radius, top + 2f * radius);
        outline.arcTo(arcRect, startAngle, 90f, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawPath(outline, basePaint);
        if (measure == null || perimeter <= 0f) return;

        float length = perimeter * SEGMENT_FRACTION;
        float start = progress * perimeter;
        float end = start + length;
        segment.reset();
        if (end <= perimeter) {
            measure.getSegment(start, end, segment, true);
        } else {
            measure.getSegment(start, perimeter, segment, true);
            measure.getSegment(0f, end - perimeter, segment, true);
        }
        canvas.drawPath(segment, glowPaint);
        canvas.drawPath(segment, progressPaint);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        stopAnimator();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(CYCLE_MS);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    private void stopAnimator() {
        ValueAnimator running = animator;
        animator = null;
        if (running != null) {
            running.cancel();
            running.removeAllUpdateListeners();
        }
    }
}
