/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Adapted for Melo. See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.instagram.patches.feed.rounded;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.lang.ref.WeakReference;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.Settings;

/**
 * Rounds the video and photo frames inside the Reels viewer while {@link Settings#ROUNDED_REEL_CORNERS}
 * is enabled, following each frame's visible children so short/letterboxed reels round the video itself.
 */
public final class ReelCorners {
    static final String FRAME = "clips_viewer_video_layout";
    static final String PHOTO_FRAME = "clips_single_image_media_content";
    static final String CAROUSEL_PHOTO = "clips_carousel_image_media_content";
    static final String[] PHOTO_FRAMES = {PHOTO_FRAME, CAROUSEL_PHOTO};
    static final int MAX_VIEWS = 12000;
    static final float RADIUS_DP = 16f;
    private static final long DECOR_SCAN_COOLDOWN_MS = 350L;

    private static final RoundedFrames rounded = new RoundedFrames(true);
    private static volatile int[] cachedIds;
    private static WeakReference<ViewGroup> cachedHost = new WeakReference<>(null);
    private static long lastDecorScanAt = -DECOR_SCAN_COOLDOWN_MS;

    private ReelCorners() {
    }

    static boolean wanted() {
        return Boolean.TRUE.equals(SharedPref.getBooleanPref(Settings.ROUNDED_REEL_CORNERS));
    }

    static boolean isEmpty() {
        return rounded.isEmpty();
    }

    public static void register() {
        RoundedViewWatcher.register(MEMBER);
    }

    static void watch(Activity activity) {
        try {
            if (!RoundedViewWatcher.joined(activity, MEMBER)) {
                RoundedViewWatcher.join(activity, MEMBER);
            }
        } catch (Throwable ignored) {
        }
    }

    static void unwatch(Activity activity) {
        try {
            RoundedViewWatcher.leave(activity, MEMBER);
        } catch (Throwable ignored) {
        }
    }

    private static final RoundedViewWatcher.Member MEMBER = new RoundedViewWatcher.Member() {
        @Override
        public boolean active() {
            return wanted() || !rounded.isEmpty();
        }

        @Override
        public boolean preDraw(Activity activity, boolean laidOut) {
            try {
                if (!wanted()) {
                    if (!rounded.isEmpty()) rounded.putBack();
                    cachedHost = new WeakReference<>(null);
                    lastDecorScanAt = -DECOR_SCAN_COOLDOWN_MS;
                    RoundedViewWatcher.leave(activity, this);
                    return false;
                }
                if (!laidOut) {
                    rounded.followChildren();
                    return false;
                }
                int[] ids = resolveIds(activity);
                if (ids[0] == 0) return false;
                float radius = RADIUS_DP * activity.getResources().getDisplayMetrics().density;
                ViewGroup host = cachedHost.get();
                if (host != null && host.isAttachedToWindow() && host.isShown()) {
                    if (walk(host, ids, radius, new int[]{MAX_VIEWS})) return false;
                }
                long now = SystemClock.uptimeMillis();
                if (now - lastDecorScanAt < DECOR_SCAN_COOLDOWN_MS) return false;
                lastDecorScanAt = now;
                walk(activity.getWindow().getDecorView(), ids, radius, new int[]{MAX_VIEWS});
            } catch (Throwable ignored) {
            }
            return false;
        }

        private int[] resolveIds(Activity activity) {
            int[] current = cachedIds;
            if (current != null) return current;
            String pkg = activity.getPackageName();
            int video = activity.getResources().getIdentifier(FRAME, "id", pkg);
            int[] resolved = new int[1 + PHOTO_FRAMES.length];
            resolved[0] = video;
            for (int i = 0; i < PHOTO_FRAMES.length; i++) {
                resolved[i + 1] = activity.getResources().getIdentifier(PHOTO_FRAMES[i], "id", pkg);
            }
            if (video != 0) cachedIds = resolved;
            return resolved;
        }

        private boolean walk(View view, int[] ids, float radius, int[] budget) {
            if (budget[0]-- <= 0 || view.getVisibility() == View.GONE) return false;
            if (isFrame(view.getId(), ids)) {
                rounded.round(view, radius);
                cacheHost(view);
                return true;
            }
            boolean found = false;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    found |= walk(group.getChildAt(i), ids, radius, budget);
                }
            }
            return found;
        }

        private boolean isFrame(int id, int[] ids) {
            if (id == View.NO_ID) return false;
            for (int candidate : ids) {
                if (candidate != 0 && candidate == id) return true;
            }
            return false;
        }

        private void cacheHost(View frame) {
            ViewParent parent = frame.getParent();
            if (parent instanceof ViewGroup && parent.getParent() instanceof ViewGroup) {
                cachedHost = new WeakReference<>((ViewGroup) parent.getParent());
            } else if (parent instanceof ViewGroup) {
                cachedHost = new WeakReference<>((ViewGroup) parent);
            }
        }
    };

    static void idsForTests(int videoId, int singlePhotoId, int carouselPhotoId) {
        cachedIds = new int[]{videoId, singlePhotoId, carouselPhotoId};
    }

    static void resetForTests() {
        cachedIds = null;
        cachedHost = new WeakReference<>(null);
        lastDecorScanAt = -DECOR_SCAN_COOLDOWN_MS;
        rounded.putBack();
    }
}
