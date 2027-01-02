/*
 * Copyright (C) 2026 HushGram / Hush+ contributors & Meloneko contributors
 * https://github.com/sherifrahim/HushPlus
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.userprofile;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;

/**
 * Drawable rendered behind a profile header ({@link ProfileCover}): extends from the top edge
 * of the screen down past the profile action buttons, fading smoothly into the page background.
 */
final class ProfileCoverPhoto extends Drawable {
    static final long FADE_MS = 350L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "meloneko-profile-cover");
        thread.setDaemon(true);
        return thread;
    });

    private final int base;
    private final Paint now = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint before = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint shade = new Paint(Paint.DITHER_FLAG);
    private final RectF place = new RectF();
    @Nullable private Bitmap bitmap;
    @Nullable private Bitmap last;
    private float above;
    private float end;
    private long shownAt;

    ProfileCoverPhoto(boolean night) {
        base = night ? 0x000000 : 0xFFFFFF;
    }

    /** Starts {@code above} px over the view's top edge and ends {@code end} px below it. */
    void place(float above, float end) {
        if (this.above == above && this.end == end) return;
        this.above = above;
        this.end = end;
        make();
        invalidateSelf();
    }

    void show(@NonNull Bitmap photo) {
        last = bitmap;
        bitmap = photo;
        shownAt = SystemClock.uptimeMillis();
        make();
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        make();
    }

    private void make() {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            place.setEmpty();
            return;
        }
        place.set(bounds.left, bounds.top - above, bounds.right, bounds.top + end);
        if (place.width() <= 0f || place.height() <= 0f) return;
        now.setShader(bitmap == null ? null : fading(bitmap));
        before.setShader(last == null ? null : fading(last));
        // Stronger scrim behind the status bar / top bar icons and lower text/action buttons,
        // while keeping the middle clear so the cover photo breathes in both light and dark modes.
        shade.setShader(new LinearGradient(
                0f, place.top, 0f, place.bottom,
                scrimColors(base),
                new float[]{0f, 0.18f, 0.36f, 0.6f, 0.85f, 1f},
                Shader.TileMode.CLAMP
        ));
    }

    static int[] scrimColors(int base) {
        int rgb = base & 0x00FFFFFF;
        return new int[]{
                0xB3000000 | rgb,
                0x73000000 | rgb,
                0x26000000 | rgb,
                0x99000000 | rgb,
                0xB3000000 | rgb,
                rgb
        };
    }

    private Shader fading(@NonNull Bitmap photo) {
        BitmapShader picture = new BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        // Under ComposeShader, Paint filtering is ignored on API 33+, so set linear filtering directly.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            picture.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        }
        Matrix matrix = new Matrix();
        matrix.setValues(fill(photo.getWidth(), photo.getHeight(), place));
        picture.setLocalMatrix(matrix);
        LinearGradient fade = new LinearGradient(
                0f, place.top, 0f, place.bottom,
                new int[]{0xFF000000, 0xFF000000, 0x8C000000, 0x00000000},
                new float[]{0f, 0.52f, 0.82f, 1f},
                Shader.TileMode.CLAMP
        );
        return new ComposeShader(picture, fade, PorterDuff.Mode.DST_IN);
    }

    /** Returns the 3x3 matrix values scaling a {@code wide x tall} image to center-crop {@code target}. */
    static float[] fill(int wide, int tall, @NonNull RectF target) {
        if (wide <= 0 || tall <= 0) {
            return new float[]{1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f};
        }
        float scale = Math.max(target.width() / wide, target.height() / tall);
        return new float[]{
                scale, 0f, target.centerX() - wide * scale / 2f,
                0f, scale, target.centerY() - tall * scale / 2f,
                0f, 0f, 1f
        };
    }

    /** Captures what {@code from} currently renders (without overlay badges) into an ARGB_8888 bitmap. */
    static void copy(@Nullable ImageView from, int wide, int tall, @NonNull Consumer<Bitmap> then) {
        if (from == null || wide <= 0 || tall <= 0 || from.getWidth() <= 0 || from.getHeight() <= 0) {
            MAIN.post(() -> then.accept(null));
            return;
        }
        final int targetHeight = Math.max(1, tall);
        final Picture picture;
        try {
            Drawable shown = from.getDrawable();
            picture = new Picture();
            Canvas canvas = picture.beginRecording(wide, targetHeight);
            canvas.scale(wide / (float) from.getWidth(), targetHeight / (float) from.getHeight());
            if (shown != null) {
                canvas.translate(from.getPaddingLeft(), from.getPaddingTop());
                canvas.concat(from.getImageMatrix());
                shown.draw(canvas);
            }
            picture.endRecording();
        } catch (Throwable t) {
            Logger.printException(() -> "ProfileCoverPhoto record failed", t);
            MAIN.post(() -> then.accept(null));
            return;
        }

        WORKER.execute(() -> {
            Bitmap ready = null;
            Bitmap hardware = null;
            try {
                hardware = Bitmap.createBitmap(picture, wide, targetHeight, Bitmap.Config.HARDWARE);
                if (hardware != null) {
                    ready = hardware.copy(Bitmap.Config.ARGB_8888, false);
                }
            } catch (Throwable t) {
                Logger.printException(() -> "ProfileCoverPhoto copy failed", t);
            } finally {
                if (hardware != null && !hardware.isRecycled()) {
                    hardware.recycle();
                }
            }
            final Bitmap result = ready;
            MAIN.post(() -> then.accept(result));
        });
    }

    /** Returns true if {@code pixels} is empty or nearly uniform (e.g. an unloaded placeholder tile). */
    static boolean flat(@Nullable int[] pixels) {
        if (pixels == null || pixels.length == 0) return true;
        int first = pixels[0];
        int fr = (first >> 16) & 0xFF;
        int fg = (first >> 8) & 0xFF;
        int fb = first & 0xFF;
        int fa = first >>> 24;
        for (int pixel : pixels) {
            if (Math.abs(((pixel >> 16) & 0xFF) - fr) > 6
                    || Math.abs(((pixel >> 8) & 0xFF) - fg) > 6
                    || Math.abs((pixel & 0xFF) - fb) > 6
                    || Math.abs((pixel >>> 24) - fa) > 6) {
                return false;
            }
        }
        return true;
    }

    /** Sum of absolute RGB channel differences between two equal-sized pixel arrays. */
    static int difference(@Nullable int[] a, @Nullable int[] b) {
        if (a == null || b == null || a.length != b.length) return Integer.MAX_VALUE;
        int sum = 0;
        for (int i = 0; i < a.length; i++) {
            int pa = a[i];
            int pb = b[i];
            sum += Math.abs(((pa >> 16) & 0xFF) - ((pb >> 16) & 0xFF))
                    + Math.abs(((pa >> 8) & 0xFF) - ((pb >> 8) & 0xFF))
                    + Math.abs((pa & 0xFF) - (pb & 0xFF));
        }
        return sum;
    }

    /** Separable box blur over {@code pixels} ({@code wide x tall}) with clamped edges. */
    static void blur(@Nullable int[] pixels, int wide, int tall, int reach) {
        if (pixels == null || wide <= 0 || tall <= 0 || reach <= 0 || pixels.length < wide * tall) {
            return;
        }
        int[] line = new int[Math.max(wide, tall)];
        for (int y = 0; y < tall; y++) {
            average(pixels, y * wide, 1, wide, reach, line);
        }
        for (int x = 0; x < wide; x++) {
            average(pixels, x, wide, tall, reach, line);
        }
    }

    private static void average(int[] pixels, int start, int step, int count, int reach, int[] line) {
        for (int i = 0; i < count; i++) {
            line[i] = pixels[start + i * step];
        }
        int size = reach * 2 + 1;
        for (int i = 0; i < count; i++) {
            int r = 0;
            int g = 0;
            int b = 0;
            for (int j = -reach; j <= reach; j++) {
                int color = line[Math.max(0, Math.min(count - 1, i + j))];
                r += (color >> 16) & 0xFF;
                g += (color >> 8) & 0xFF;
                b += color & 0xFF;
            }
            pixels[start + i * step] = 0xFF000000 | ((r / size) << 16) | ((g / size) << 8) | (b / size);
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (bitmap == null || place.width() <= 0f || place.height() <= 0f) return;
        float progress = Math.min(1f, Math.max(0f, (SystemClock.uptimeMillis() - shownAt) / (float) FADE_MS));
        if (progress < 1f && last != null) {
            canvas.drawRect(place, before);
        }
        now.setAlpha(Math.round(255f * progress));
        canvas.drawRect(place, now);
        canvas.drawRect(place, shade);
        if (progress < 1f) {
            invalidateSelf();
        } else {
            last = null;
        }
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(@Nullable ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
