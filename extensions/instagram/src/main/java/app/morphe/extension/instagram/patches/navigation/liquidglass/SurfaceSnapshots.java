/*
 * Ported from southstar21-patches (https://github.com/southstar21dev/southstar21-patches)
 * for Melo. See the included NOTICE and LICENSES/AndroidLiquidGlass-Apache-2.0.txt files.
 */
package app.morphe.extension.instagram.patches.navigation.liquidglass;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * The video surfaces playing under the bar, and copies of them where the system allows it.
 * <p>
 * Instagram plays feed videos in SurfaceViews, which the system composites as separate layers:
 * their pixels never pass through the view hierarchy, so when the glass re-records what's
 * behind it, a playing video is only a transparent hole there. Left alone the glass filled
 * the hole with its base color and turned solid, and the edge blur had nothing to blur.
 * <p>
 * So the recordings fill their base color everywhere except the visible videos
 * ({@link #drawBase}), and the live video shows through the glass there. Where a surface can be
 * copied with {@link PixelCopy}, {@link #draw} also puts a small copy (blurred anyway) into the
 * hole, behind the video's own overlays (mute button, captions). Instagram's player draws into
 * a separate layer under its SurfaceView, so its copies come back empty ("no data"); those
 * surfaces are only retried now and then.
 */
@SuppressLint("NewApi")
final class SurfaceSnapshots {
    private static final long SCAN_MS = 400;
    /** Copies are this many times smaller than the surface on each side. */
    private static final int DOWNSCALE = 4;

    private final View bar;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Entry> entries = new ArrayList<>();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final int[] location = new int[2];
    private final int[] parentLocation = new int[2];
    private final Rect visible = new Rect();
    private final RectF bounds = new RectF();
    private final RectF clip = new RectF();
    private long lastScan;
    /** No copies are started before this (uptime ms), for every instance: see {@link #pauseCopies}. */
    private static long pausedUntil;
    /** How long to wait before trying again to copy a surface that had nothing to copy. */
    private static final long RETRY_MS = 3000;
    /** Copies older than this are stale (the video moved on) and are not drawn. */
    private static final long MAX_COPY_AGE_MS = 150;
    /** Minimum gap between copy requests for one surface: copies landing mid-frame at
     *  unbounded rate tear against the live video under the glass. */
    private static final long MIN_COPY_INTERVAL_MS = 33;
    /** After a surface stops moving, wait this long before copying it again. */
    private static final long SETTLE_MS = 80;

    private static final class Entry {
        final WeakReference<SurfaceView> view;
        /** The latest finished copy, and the one being copied into. */
        Bitmap shown, spare;
        boolean inFlight;
        /** When copying may be tried again after a failure; logged once per surface. */
        long retryAt;
        boolean failureLogged;
        /** Surface bounds (parent coords) when {@link #shown} was captured; a moved surface
         *  (reel swipe/scroll) makes the copy stale, and drawing it at the new position
         *  double-images against the live video. */
        final RectF capturedBounds = new RectF();
        /** Where {@link #shown} is drawn (parent coords): the cropped strip behind the bar. */
        final RectF drawBounds = new RectF();
        /** Uptime when {@link #shown} finished copying; old copies are dropped, not drawn. */
        long capturedAt;
        /** Uptime of the last copy request, for throttling. */
        long lastRequestAt;
        /** Bounds the in-flight copy was requested at. */
        final RectF requestedBounds = new RectF();
        /** Bounds at the last update; changing bounds mean the surface is moving
         *  (reel swipe in either direction, sheet drag), when copies only tear. */
        final RectF lastBounds = new RectF();
        /** No copies are drawn or requested before this while the surface settles. */
        long settleUntil;

        Entry(SurfaceView view) {
            this.view = new WeakReference<>(view);
        }
    }

    SurfaceSnapshots(View bar) {
        this.bar = bar;
        // Only fills what's still transparent: the holes the surfaces punched.
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OVER));
    }

    /**
     * Starts no copies for {@code ms}: a page switch draws a whole new page, and a copy then runs
     * on the render thread at the worst moment. Videos show through live meanwhile.
     */
    static void pauseCopies(long ms) {
        pausedUntil = SystemClock.uptimeMillis() + ms;
    }

    /**
     * Once a frame: refreshes the copies of the video surfaces that overlap {@code region}, in
     * the bar's parent's coordinates.
     */
    void update(RectF region) {
        if (!(bar.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) bar.getParent();
        long now = SystemClock.uptimeMillis();
        if (now - lastScan > SCAN_MS) {
            lastScan = now;
            rescan(parent);
        }
        if (entries.isEmpty() || now < pausedUntil) return;
        parent.getLocationInWindow(parentLocation);
        for (Entry entry : entries) {
            SurfaceView view = entry.view.get();
            if (!usable(view) || !visibleBounds(view)) continue;
            if (!RectF.intersects(clip, region)) continue;
            // The surface moved since the copy was taken (reel swipe, scroll): the copy no
            // longer lines up with the live video, so drop it instead of double-imaging.
            if (entry.shown != null && !bounds.equals(entry.capturedBounds)) {
                entry.shown = null;
            }
            // Still moving (bounds changed since last frame): copies taken now land
            // misaligned. Wait for it to settle; live video shows through meanwhile.
            if (!bounds.equals(entry.lastBounds)) {
                entry.lastBounds.set(bounds);
                entry.settleUntil = now + SETTLE_MS;
                entry.shown = null;
            }
            if (now < entry.settleUntil) continue;
            if (now < entry.retryAt) continue;
            if (now - entry.lastRequestAt < MIN_COPY_INTERVAL_MS) continue;
            request(entry, view, region);
        }
    }

    /**
     * Whether a finished copy of a video shows in {@code region} (the bar's parent's
     * coordinates): it plays on without the views knowing, so the glass has to be recorded again
     * every frame to follow it.
     */
    boolean copying(RectF region) {
        if (entries.isEmpty() || !(bar.getParent() instanceof ViewGroup)) return false;
        ((ViewGroup) bar.getParent()).getLocationInWindow(parentLocation);
        long now = SystemClock.uptimeMillis();
        for (Entry entry : entries) {
            SurfaceView view = entry.view.get();
            if (entry.shown == null || !usable(view) || !visibleBounds(view)) continue;
            if (!bounds.equals(entry.capturedBounds)) continue;
            if (now - entry.capturedAt > MAX_COPY_AGE_MS) continue;
            if (RectF.intersects(clip, region)) return true;
        }
        return false;
    }

    /**
     * Fills {@code color} behind what {@code canvas} (in the bar's parent's coordinates) holds,
     * standing in for the window's background, except where a video is visible: there the
     * recording stays transparent so the live video shows through.
     */
    void drawBase(Canvas canvas, int color) {
        int save = canvas.save();
        if (!entries.isEmpty() && bar.getParent() instanceof ViewGroup) {
            ((ViewGroup) bar.getParent()).getLocationInWindow(parentLocation);
            for (Entry entry : entries) {
                SurfaceView view = entry.view.get();
                // A copy fills the hole itself; leave only uncopied videos open. A copy from
                // before the surface moved does not count: the live video shows through
                // until a fresh copy lands, instead of a misaligned stale frame.
                if (!usable(view) || !visibleBounds(view)) continue;
                if (entry.shown != null && bounds.equals(entry.capturedBounds)) continue;
                canvas.clipOutRect(clip);
            }
        }
        canvas.drawColor(color, PorterDuff.Mode.DST_OVER);
        canvas.restoreToCount(save);
    }

    /**
     * Draws the latest copies into {@code canvas}, which is in the bar's parent's coordinates,
     * behind what it already holds. Call after recording the content, before the base color.
     */
    void draw(Canvas canvas) {
        if (entries.isEmpty() || !(bar.getParent() instanceof ViewGroup)) return;
        ((ViewGroup) bar.getParent()).getLocationInWindow(parentLocation);
        long now = SystemClock.uptimeMillis();
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            SurfaceView view = entry.view.get();
            if (entry.shown == null || !usable(view) || !visibleBounds(view)) continue;
            if (!bounds.equals(entry.capturedBounds)) continue;
            if (now - entry.capturedAt > MAX_COPY_AGE_MS) continue;
            int save = canvas.save();
            canvas.clipRect(clip);
            canvas.drawBitmap(entry.shown, null, entry.drawBounds, paint);
            canvas.restoreToCount(save);
            break;
        }
    }

    private static boolean usable(SurfaceView view) {
        return view != null && view.isAttachedToWindow() && view.getVisibility() == View.VISIBLE
                && view.getWidth() > 0 && view.getHeight() > 0
                && view.getHolder().getSurface() != null && view.getHolder().getSurface().isValid();
    }

    /** Sets {@link #bounds} (the whole surface) and {@link #clip} (its visible part), in the parent's coordinates. */
    private boolean visibleBounds(SurfaceView view) {
        view.getLocationInWindow(location);
        float left = location[0] - parentLocation[0];
        float top = location[1] - parentLocation[1];
        bounds.set(left, top, left + view.getWidth(), top + view.getHeight());
        if (!view.getGlobalVisibleRect(visible)) return false;
        View root = view.getRootView();
        root.getLocationInWindow(location);
        clip.set(visible.left + location[0] - parentLocation[0], visible.top + location[1] - parentLocation[1],
                visible.right + location[0] - parentLocation[0], visible.bottom + location[1] - parentLocation[1]);
        return !clip.isEmpty();
    }

    private void request(Entry entry, SurfaceView view, RectF region) {
        if (entry.inFlight) return;
        // Copy only the strip of the surface behind the bar (plus margin for the blur),
        // not the whole reel: less GPU work per copy, and the copy lines up with the
        // region the glass actually samples.
        Rect src = new Rect();
        float margin = region.height();
        src.left = Math.max(0, (int) (region.left - margin - bounds.left));
        src.top = Math.max(0, (int) (region.top - margin - bounds.top));
        src.right = Math.min(view.getWidth(), (int) (region.right + margin - bounds.left));
        src.bottom = Math.min(view.getHeight(), (int) (region.bottom + margin - bounds.top));
        if (src.isEmpty()) return;
        int w = Math.max(1, src.width() / DOWNSCALE);
        int h = Math.max(1, src.height() / DOWNSCALE);
        if (entry.spare == null || entry.spare.getWidth() != w || entry.spare.getHeight() != h) {
            entry.spare = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        Bitmap target = entry.spare;
        entry.inFlight = true;
        entry.lastRequestAt = SystemClock.uptimeMillis();
        entry.requestedBounds.set(bounds);
        final RectF copyBounds = new RectF(
                bounds.left + src.left, bounds.top + src.top,
                bounds.left + src.right, bounds.top + src.bottom);
        try {
            PixelCopy.request(view, src, target, result -> {
                entry.inFlight = false;
                if (result != PixelCopy.SUCCESS) {
                    // Nothing to copy (the player draws into a layer of its own): the live video
                    // shows through instead. Try again later rather than every frame.
                    entry.retryAt = SystemClock.uptimeMillis() + RETRY_MS;
                    entry.shown = null;
                    if (!entry.failureLogged) {
                        entry.failureLogged = true;
                        android.util.Log.i(LiquidGlassNavBar.TAG, "Can't copy the video under the bar "
                                + "(PixelCopy result " + result + "), letting it show through instead");
                    }
                    return;
                }
                Bitmap previous = entry.shown;
                entry.shown = target;
                entry.spare = previous;
                entry.capturedBounds.set(entry.requestedBounds);
                entry.drawBounds.set(copyBounds);
                entry.capturedAt = SystemClock.uptimeMillis();
            }, handler);
        } catch (RuntimeException e) {
            // A surface torn down between the check and the copy.
            entry.inFlight = false;
            entry.retryAt = SystemClock.uptimeMillis() + RETRY_MS;
        }
    }

    /** Finds the SurfaceViews among the content under the bar, keeping the copies of ones still there. */
    private void rescan(ViewGroup parent) {
        List<SurfaceView> found = new ArrayList<>();
        int barIndex = parent.indexOfChild(bar);
        for (int i = 0; i < barIndex; i++) collect(parent.getChildAt(i), found);
        List<Entry> kept = new ArrayList<>();
        for (SurfaceView view : found) {
            Entry existing = null;
            for (Entry entry : entries) {
                if (entry.view.get() == view) {
                    existing = entry;
                    break;
                }
            }
            kept.add(existing != null ? existing : new Entry(view));
        }
        entries.clear();
        entries.addAll(kept);
    }

    private static void collect(View view, List<SurfaceView> out) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof SurfaceView) {
            out.add((SurfaceView) view);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), out);
        }
    }
}
