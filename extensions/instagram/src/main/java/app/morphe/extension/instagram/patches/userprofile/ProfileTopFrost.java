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
 * On API 31+ with hardware acceleration, records sibling views below the bar into a downsampled
 * {@link RenderNode} and mirrors it upwards with a blur and subtle melt gradient. Falls back
 * cleanly to a themed solid/translucent backdrop on API 28-30 or software canvases.
 */
final class ProfileTopFrost extends Drawable {
    private static final int BLUR_DP = 12;
    private static final int DOWNSAMPLE = 4;
    private static final long RECORD_INTERVAL_MS = 180L;
    private static final int MAX_FAILURES = 3;
    private static final long FAILURE_BACKOFF_MS = 5_000L;

    private final View bar;
    private final int base;
    private final Paint tint = new Paint(Paint.DITHER_FLAG);
    private final Paint solid = new Paint();
    private final Paint meltTint = new Paint();
    private final RectF whole = new RectF();
    private final RectF past = new RectF();

    @Nullable private RenderNode backdrop;
    @Nullable private RenderNode meltNode;
    private int meltHeight;
    private boolean recorded;
    private long recordedAt;
    private float lastX;
    private float lastY;
    private float lastW;
    private float lastH;
    private float nodePad;
    private float nodeLeft;
    private float nodeScaleX = 1f;
    private int failures;
    private long backoffUntil;

    private int above;
    private float melt;
    private float shows;
    private float moved;

    ProfileTopFrost(@NonNull View bar, boolean night) {
        this.bar = bar;
        this.base = night ? 0x000000 : 0xFFFFFF;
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
        tint.setShader(new LinearGradient(
                0f, whole.top, 0f, whole.bottom,
                new int[]{0x99000000 | base, 0x80000000 | base, 0x40000000 | base},
                new float[]{0f, 0.6f, 1f},
                Shader.TileMode.CLAMP
        ));
        past.set(whole.left, whole.bottom, whole.right, whole.bottom + Math.min(melt, whole.height()));
        meltTint.setColor(0x40000000 | base);
        invalidateSelf();
    }

    /** Updates visible opacity {@code share} in [0, 1] and records the area under the bar when due. */
    void show(float share) {
        float nextMoved = Math.min(0f, bar.getY() - bar.getTop());
        if (this.moved != nextMoved) {
            this.moved = nextMoved;
            make();
        }
        float clamped = Math.max(0f, Math.min(1f, share));
        boolean updated = false;
        if (clamped > 0f && whole.height() > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            updated = recordUnder(SystemClock.uptimeMillis());
        }
        if (this.shows == clamped && !updated) return;
        this.shows = clamped;
        invalidateSelf();
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private boolean recordUnder(long now) {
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

        RectF under = under();
        float x = bar.getX() + under.left;
        float y = bar.getY() + under.top;
        float width = under.width();
        float height = under.height();
        if (width <= 0f || height <= 0f) {
            boolean wasRecorded = recorded;
            recorded = false;
            return wasRecorded;
        }

        boolean same = recorded && x == lastX && y == lastY && width == lastW && height == lastH;
        if (same && now - recordedAt < RECORD_INTERVAL_MS) return false;

        try {
            float density = bar.getResources().getDisplayMetrics().density;
            float scale = 1f / DOWNSAMPLE;
            float pad = Math.max(4f, BLUR_DP * density);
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
            if (node == null) {
                node = new RenderNode("meloneko-profile-top-frost");
                float blurPx = Math.max(1f, BLUR_DP * density * scale);
                ColorMatrix sat = new ColorMatrix();
                sat.setSaturation(1.4f);
                node.setRenderEffect(RenderEffect.createChainEffect(
                        RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(sat)),
                        RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                ));
                backdrop = node;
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

    private RectF under() {
        return new RectF(whole.left, whole.bottom, whole.right, whole.bottom + whole.height());
    }

    void release() {
        recorded = false;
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
            solid.setColor(0xFF000000 | base);
            canvas.drawRect(whole, solid);

            boolean blurred = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && recorded && backdrop != null
                    && canvas.isHardwareAccelerated()) {
                RectF under = under();
                int flipped = canvas.save();
                try {
                    canvas.clipRect(whole);
                    canvas.scale(1f, -1f, 0f, whole.bottom);
                    blurred = drawBlurred(canvas, under);
                } finally {
                    canvas.restoreToCount(flipped);
                }
                if (blurred) {
                    canvas.drawRect(whole, tint);
                    if (!past.isEmpty()) {
                        drawMelted(canvas, under);
                    }
                }
            }
        } finally {
            canvas.restoreToCount(layer);
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private boolean drawBlurred(@NonNull Canvas canvas, @NonNull RectF target) {
        RenderNode node = backdrop;
        if (node == null) return false;
        int saved = canvas.save();
        try {
            canvas.clipRect(target);
            canvas.translate(target.left + nodeLeft, target.top - nodePad);
            canvas.scale(nodeScaleX, DOWNSAMPLE);
            canvas.drawRenderNode(node);
            return true;
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private void drawMelted(@NonNull Canvas canvas, @NonNull RectF under) {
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
                            new int[]{0xFF000000, 0xD9000000, 0x59000000, 0x00000000},
                            new float[]{0f, 0.4f, 0.75f, 1f},
                            Shader.TileMode.CLAMP
                    )),
                    BlendMode.DST_IN
            ));
        }
        Canvas inner = meltNode.beginRecording(wide, tall);
        try {
            inner.translate(-past.left, -past.top);
            inner.drawRect(past, solid);
            drawBlurred(inner, under);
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
