/*
 * Copyright (C) 2026 HushGram / Hush+ contributors & Meloneko contributors
 * https://github.com/sherifrahim/HushPlus
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.userprofile;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/**
 * Frosted background drawn behind the profile top bar once the page scrolls beneath it.
 * <p>
 * When profile content overlaps the top bar ({@code overContent == true}), records the exact
 * region behind the bar right-side up into a downsampled {@link RenderNode} and blurs it on
 * the GPU (API 31+). On pushed profiles where the list starts below the top bar
 * ({@code overContent == false}), samples a heavily blurred ambient color wash from the top edge
 * below the bar (never vertically mirrored) under a smooth frosted scrim, so text and photos
 * never appear inverted.
 */
final class ProfileTopFrost extends Drawable {
    private static final int DIRECT_BLUR_DP = 14;
    private static final int DIRECT_DOWNSAMPLE = 4;
    private static final int AMBIENT_BLUR_DP = 24;
    private static final int AMBIENT_DOWNSAMPLE = 8;
    static final long SCROLL_RECORD_INTERVAL_MS = 32L;
    static final long IDLE_RECORD_INTERVAL_MS = 180L;
    private static final int MAX_FAILURES = 3;
    private static final long FAILURE_BACKOFF_MS = 5_000L;

    private final View bar;
    private final int base;
    private final Paint tint = new Paint(Paint.DITHER_FLAG);
    private final Paint solid = new Paint();
    private final Paint meltTint = new Paint(Paint.DITHER_FLAG);
    private final RectF whole = new RectF();
    private final RectF past = new RectF();

    @Nullable private RenderNode backdrop;
    @Nullable private RenderNode meltNode;
    private boolean nodeAmbient;
    private int meltHeight;
    private boolean recorded;
    private long recordedAt;
    private float lastX;
    private float lastY;
    private float lastW;
    private float lastH;
    private float lastScroll = Float.NaN;
    private float nodePad;
    private float nodeLeft;
    private float nodeScaleX = 1f;
    private int nodeDownsample = DIRECT_DOWNSAMPLE;
    private int failures;
    private long backoffUntil;

    private int above;
    private float melt;
    private float shows;
    private float moved;
    private boolean overContent;

    ProfileTopFrost(@NonNull View bar, boolean night) {
        this.bar = bar;
        this.base = night ? 0x000000 : 0xFFFFFF;
    }

    void setOverContent(boolean overContent) {
        if (this.overContent == overContent) return;
        this.overContent = overContent;
        // Recreate node with the matching downsample/blur radius on mode switch.
        release();
        make();
    }

    void melt(float meltPx) {
        if (Math.abs(this.melt - meltPx) < 0.5f) return;
        this.melt = meltPx;
        make();
    }

    void above(int abovePx) {
        if (this.above == abovePx) return;
        this.above = abovePx;
        make();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        make();
    }

    private void make() {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            whole.setEmpty();
            past.setEmpty();
            return;
        }
        whole.set(
                bounds.left,
                bounds.top - above - moved,
                bounds.right,
                Math.max(bounds.top, bounds.bottom) + Math.max(0f, -moved - bounds.height())
        );
        int[] tintColors = overContent
                ? new int[]{0xAA000000 | base, 0x8A000000 | base, 0x4D000000 | base}
                : new int[]{0xCC000000 | base, 0xB8000000 | base, 0x7A000000 | base};
        tint.setShader(new LinearGradient(
                0f, whole.top, 0f, whole.bottom,
                tintColors,
                new float[]{0f, 0.62f, 1f},
                Shader.TileMode.CLAMP
        ));
        past.set(whole.left, whole.bottom, whole.right, whole.bottom + Math.min(melt, whole.height()));
        meltTint.setShader(new LinearGradient(
                0f, past.top, 0f, past.bottom,
                new int[]{0x4D000000 | base, 0x1F000000 | base, base},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
        invalidateSelf();
    }

    /** Updates visible opacity {@code share} in [0, 1] and records backdrop when due. */
    void show(float share) {
        show(share, Float.NaN);
    }

    /** Updates visible opacity {@code share} and scroll position to keep recordings responsive. */
    void show(float share, float scrollOffset) {
        float nextMoved = Math.min(0f, bar.getY() - bar.getTop());
        if (this.moved != nextMoved) {
            this.moved = nextMoved;
            make();
        }
        float clamped = Math.max(0f, Math.min(1f, share));
        boolean updated = false;
        if (clamped > 0f && whole.height() > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            updated = recordBackdrop(SystemClock.uptimeMillis(), scrollOffset);
        }
        if (this.shows == clamped && !updated) return;
        this.shows = clamped;
        invalidateSelf();
    }

    /** Returns the rect in bar coordinates to sample: directly behind when overlapping, else below. */
    static RectF sampleRect(boolean overContent, @NonNull RectF whole) {
        if (overContent) {
            return new RectF(whole);
        }
        return new RectF(whole.left, whole.bottom, whole.right, whole.bottom + whole.height());
    }

    static boolean shouldRefresh(
            boolean recorded,
            boolean sameBounds,
            boolean scrollChanged,
            long elapsedMs
    ) {
        if (!recorded || !sameBounds) return true;
        long minInterval = scrollChanged ? SCROLL_RECORD_INTERVAL_MS : IDLE_RECORD_INTERVAL_MS;
        return elapsedMs >= minInterval;
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private boolean recordBackdrop(long now, float scrollOffset) {
        if (now < backoffUntil) return false;
        ViewParent parent = bar.getParent();
        if (!(parent instanceof ViewGroup) || whole.width() <= 0f || whole.height() <= 0f) {
            boolean wasRecorded = recorded;
            recorded = false;
            return wasRecorded;
        }
        ViewGroup source = (ViewGroup) parent;
        int index = source.indexOfChild(bar);
        if (index <= 0) {
            boolean wasRecorded = recorded;
            recorded = false;
            return wasRecorded;
        }

        RectF target = sampleRect(overContent, whole);
        float x = bar.getX() + target.left;
        float y = bar.getY() + target.top;
        float width = target.width();
        float height = target.height();
        if (width <= 0f || height <= 0f) {
            boolean wasRecorded = recorded;
            recorded = false;
            return wasRecorded;
        }

        boolean ambient = !overContent;
        boolean sameBounds = x == lastX && y == lastY && width == lastW && height == lastH
                && nodeAmbient == ambient;
        boolean scrollChanged = !Float.isNaN(scrollOffset) && scrollOffset != lastScroll;
        if (!shouldRefresh(recorded, sameBounds, scrollChanged, now - recordedAt)) {
            return false;
        }

        try {
            float density = bar.getResources().getDisplayMetrics().density;
            int downsample = ambient ? AMBIENT_DOWNSAMPLE : DIRECT_DOWNSAMPLE;
            int blurDp = ambient ? AMBIENT_BLUR_DP : DIRECT_BLUR_DP;
            float scale = 1f / downsample;
            float pad = Math.max(4f, blurDp * density);
            float left = Math.max(0f, x - pad);
            float wide = Math.min(source.getWidth(), x + width + pad) - left;
            if (wide <= 0f) {
                boolean wasRecorded = recorded;
                recorded = false;
                return wasRecorded;
            }
            float tall = height + 2f * pad;
            int nodeW = Math.max(1, (int) Math.ceil(wide * scale));
            int nodeH = Math.max(1, (int) Math.ceil(tall * scale));

            RenderNode node = backdrop;
            if (node == null || nodeAmbient != ambient) {
                if (node != null) node.discardDisplayList();
                node = new RenderNode("meloneko-profile-top-frost");
                float blurPx = Math.max(1f, blurDp * density * scale);
                ColorMatrix sat = new ColorMatrix();
                sat.setSaturation(ambient ? 1.15f : 1.35f);
                node.setRenderEffect(RenderEffect.createChainEffect(
                        RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(sat)),
                        RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                ));
                backdrop = node;
                nodeAmbient = ambient;
                nodeDownsample = downsample;
            }
            node.setPosition(0, 0, nodeW, nodeH);
            float top = y - pad;
            Canvas recording = node.beginRecording(nodeW, nodeH);
            try {
                recording.scale(nodeW / wide, scale);
                recording.translate(-left, -top);
                recording.clipRect(left, top, left + wide, top + tall);
                for (int i = 0; i < index; i++) {
                    View sibling = source.getChildAt(i);
                    if (sibling == null || sibling.getVisibility() != View.VISIBLE
                            || sibling.getWidth() <= 0 || sibling.getHeight() <= 0) {
                        continue;
                    }
                    drawSkippingSurfaces(recording, sibling);
                }
            } finally {
                node.endRecording();
            }

            nodePad = pad;
            nodeLeft = left - x;
            nodeScaleX = wide / nodeW;
            lastX = x;
            lastY = y;
            lastW = width;
            lastH = height;
            lastScroll = scrollOffset;
            recordedAt = now;
            recorded = true;
            failures = 0;
            return true;
        } catch (Throwable ignored) {
            boolean wasRecorded = recorded;
            recorded = false;
            if (++failures >= MAX_FAILURES) {
                backoffUntil = now + FAILURE_BACKOFF_MS;
                failures = 0;
            }
            return wasRecorded;
        }
    }

    private static void drawSkippingSurfaces(@NonNull Canvas canvas, @NonNull View view) {
        if (view instanceof SurfaceView || view instanceof TextureView) return;
        int saved = canvas.save();
        try {
            canvas.translate(view.getX(), view.getY());
            if (!hasSurfaceDescendant(view)) {
                view.draw(canvas);
                return;
            }
            if (!(view instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) view;
            if (group.getBackground() != null) {
                group.getBackground().draw(canvas);
            }
            canvas.translate(-group.getScrollX(), -group.getScrollY());
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE
                        || child.getWidth() <= 0 || child.getHeight() <= 0) {
                    continue;
                }
                drawSkippingSurfaces(canvas, child);
            }
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    private static boolean hasSurfaceDescendant(@NonNull View view) {
        if (view instanceof SurfaceView || view instanceof TextureView) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child != null && hasSurfaceDescendant(child)) return true;
        }
        return false;
    }

    void release() {
        recorded = false;
        lastScroll = Float.NaN;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (backdrop != null) backdrop.discardDisplayList();
            if (meltNode != null) meltNode.discardDisplayList();
        }
        backdrop = null;
        meltNode = null;
        meltHeight = 0;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (shows <= 0f || whole.width() <= 0f || whole.height() <= 0f) return;
        int layer = shows < 1f
                ? canvas.saveLayerAlpha(
                        whole.left, whole.top, whole.right,
                        Math.max(whole.bottom, past.bottom),
                        Math.round(255f * shows)
                )
                : canvas.save();
        try {
            boolean blurred = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && recorded && backdrop != null
                    && canvas.isHardwareAccelerated()) {
                // Draw right-side up — never vertically mirrored.
                float offsetY = overContent ? 0f : -whole.height();
                RectF srcRect = sampleRect(overContent, whole);
                blurred = drawBlurred(canvas, srcRect, whole, offsetY);
                if (blurred) {
                    canvas.drawRect(whole, tint);
                    if (!past.isEmpty()) {
                        drawMelted(canvas);
                    }
                }
            }
            if (!blurred) {
                solid.setColor((overContent ? 0xD8000000 : 0xEB000000) | base);
                canvas.drawRect(whole, solid);
                if (!past.isEmpty()) {
                    canvas.drawRect(past, meltTint);
                }
            }
        } finally {
            canvas.restoreToCount(layer);
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private boolean drawBlurred(
            @NonNull Canvas canvas,
            @NonNull RectF srcRect,
            @NonNull RectF clipRect,
            float offsetY
    ) {
        RenderNode node = backdrop;
        if (node == null) return false;
        int saved = canvas.save();
        try {
            canvas.clipRect(clipRect);
            canvas.translate(srcRect.left + nodeLeft, srcRect.top + offsetY - nodePad);
            canvas.scale(nodeScaleX, nodeDownsample);
            canvas.drawRenderNode(node);
            return true;
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private void drawMelted(@NonNull Canvas canvas) {
        // Soft translucent feather below the bar — no opaque solid rect inside the melt node.
        if (!overContent) {
            canvas.drawRect(past, meltTint);
            return;
        }
        int wide = Math.round(past.width());
        int tall = Math.round(past.height());
        if (wide <= 0 || tall <= 0) return;
        if (meltNode == null) {
            meltNode = new RenderNode("meloneko-profile-top-melt");
        }
        meltNode.setPosition(0, 0, wide, tall);
        if (meltHeight != tall) {
            meltHeight = tall;
            meltNode.setRenderEffect(RenderEffect.createBlendModeEffect(
                    RenderEffect.createOffsetEffect(0f, 0f),
                    RenderEffect.createShaderEffect(new LinearGradient(
                            0f, 0f, 0f, tall,
                            new int[]{0xFF000000, 0xA6000000, 0x33000000, 0x00000000},
                            new float[]{0f, 0.35f, 0.72f, 1f},
                            Shader.TileMode.CLAMP
                    )),
                    BlendMode.DST_IN
            ));
        }
        Canvas inner = meltNode.beginRecording(wide, tall);
        try {
            inner.translate(-past.left, -past.top);
            drawBlurred(inner, whole, past, 0f);
            inner.drawRect(past, meltTint);
        } finally {
            meltNode.endRecording();
        }
        int saved = canvas.save();
        try {
            canvas.translate(past.left, past.top);
            canvas.drawRenderNode(meltNode);
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(@Nullable ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
