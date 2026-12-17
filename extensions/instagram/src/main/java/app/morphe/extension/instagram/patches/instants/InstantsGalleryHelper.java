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

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;

import java.io.File;
import java.lang.ref.WeakReference;

/**
 * Native bridge of the Instants gallery upload.
 *
 * Every hook anchors on a real (unobfuscated) name or a method shape:
 *
 *  - BaseFragmentActivity.onCreate           -> setActivity
 *  - the only method constructing            -> onCameraOpened
 *    QuickSnapCameraViewModel
 *  - the view model's clear method           -> onCameraClosed
 *  - the captured-photo lambda               -> substituteCaptured
 *  - QuickSnapCameraViewModel$onVideoRecorded$N.<init> -> substituteVideo
 */
public final class InstantsGalleryHelper {
    public static final String TAG = "MeloInstants";

    private static final int BUTTON_ID = 0x4D454C47;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ImageButton button;

    private static WeakReference<Activity> activityRef = new WeakReference<>(null);
    private static WeakReference<Activity> cameraActivityRef = new WeakReference<>(null);
    private static WeakReference<View> watchedContainer = new WeakReference<>(null);
    private static boolean sOverlayShown;
    private static volatile boolean cameraOpen;
    /**
     * Camera-session and pick identities: a background decode/transcode may
     * only commit its result and show its preview while both still match.
     */
    private static volatile int sCameraSession;
    private static volatile int sPickId;
    /** Identity the currently armed pending media was committed under. */
    private static int sArmedSession = -1;
    private static int sArmedPickId = -1;
    /** The picked image waiting for the next shutter press. */
    private static Bitmap sPendingBitmap;

    /** Framing state of the photo preview (zoom >= 1, pan in cutout units). */
    private static float sFrameZoom = 1f;
    private static float sFramePanX;
    private static float sFramePanY;
    private static ImageView sPreviewView;
    private static int[] sCutoutRect;

    /** First frame of the picked video, for the preview overlay. */
    private static Bitmap sPendingVideoThumb;

    /** The picked video waiting for the next shutter press, and its size. */
    private static File sPendingVideoFile;
    /** File of the picked video as first decoded, for the live looping preview. */
    private static File sPendingVideoSource;
    private static String sPendingVideoRotation;
    private static android.media.MediaPlayer sPreviewPlayer;
    private static android.view.Surface sPreviewSurface;
    private static android.view.TextureView sPreviewTexture;
    private static int sPendingVideoW;
    private static int sPendingVideoH;
    /** A picked video is being converted; shutter is blocked until it is ready. */
    private static volatile boolean sVideoProcessing;

    /** Size reported to the app for a replaced recording. */
    private static boolean sVideoSizeApplied;
    private static int sVideoSizeA;
    private static int sVideoSizeB;

    /**
     * Picked videos longer than this are refused: an instant is a ~6s clip and
     * Instagram's pipeline uses the recording's length, so a much longer pick
     * cannot be carried by it.
     */
    private static final long MAX_VIDEO_DURATION_MS = 6_500L;
    private static final long MAX_VIDEO_DURATION_LONG_MS = 60_000L;

    private InstantsGalleryHelper() {}

    /** Whether the in-settings "Upload instants from gallery" toggle is on. */
    private static boolean galleryUploadEnabled() {
        try {
            return app.morphe.extension.crimera.sharedPreference.SharedPref.getBooleanPref(
                    app.morphe.extension.instagram.settings.Settings.INSTANTS_GALLERY_UPLOAD);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** BaseFragmentActivity.onCreate — the host of every screen. */
    public static void setActivity(Activity activity) {
        activityRef = new WeakReference<>(activity);
        try {
            final Activity owner = activity;
            View decor = activity.getWindow().getDecorView();
            decor.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> {
                if (owner.isFinishing() || owner.isDestroyed()) return;
                if (!hasFocus) {
                    // Another screen (picker, archive, home) took over: keep the
                    // preview attached in the camera window so coming back shows
                    // the picked media immediately, never a camera frame first.
                    return;
                }
                if (owner != cameraActivityRef.get()) {
                    log("focus on non-camera activity");
                    return;
                }
                log("camera activity focus true");
                if (cameraOpen) {
                    MAIN.post(() -> {
                        if (!sOverlayShown && (sPendingBitmap != null || sPendingVideoThumb != null)) {
                            showPreviewOverlay();
                        }
                    });
                }
            });
        } catch (Throwable t) {
            log("focus listener failed", t);
        }
    }

    /** The activity hosting the camera screen (not one opened on top of it). */
    private static Activity cameraActivity() {
        Activity a = cameraActivityRef.get();
        if (a != null && !a.isFinishing() && !a.isDestroyed()) return a;
        Activity b = activityRef.get();
        return (b != null && !b.isFinishing() && !b.isDestroyed()) ? b : null;
    }

    /** The camera's view model is being created: the camera screen is opening. */
    public static void onCameraOpened() {
        if (!galleryUploadEnabled()) {
            // Feature off in settings: drop anything left from an earlier
            // session and leave the camera completely untouched.
            onCameraClosed();
            return;
        }
        synchronized (InstantsGalleryHelper.class) {
            sCameraSession++;
            sPickId++;
            cameraOpen = true;
            sArmedSession = -1;
            sArmedPickId = -1;
        }
        Activity activity = activityRef.get();
        if (activity != null) cameraActivityRef = new WeakReference<>(activity);
        log("camera opened");
        watchCameraContainer();
        ensureGalleryButton(30);
        MAIN.removeCallbacks(VISIBILITY_TICK);
        MAIN.postDelayed(VISIBILITY_TICK, 400);
    }

    /**
     * Keeps the preview and its capture-button taps in step with the camera
     * screen: while its container is attached, shown and the window focused
     * they are present; when another screen (picker, archive, a dialog, another
     * app) takes over they are removed, and they come back with the camera
     * screen. The header button is not touched here — it belongs to the camera
     * screen itself.
     */
    private static Boolean sLastTickVisible;

    private static final Runnable VISIBILITY_TICK = new Runnable() {
        @Override
        public void run() {
            if (!cameraOpen) return;
            Activity activity = cameraActivity();
            if (activity != null) {
                View content = activity.findViewById(android.R.id.content);
                boolean visible = false;
                if (content != null) {
                    View container = viewfinderContainer(content);
                    android.graphics.Rect rect = new android.graphics.Rect();
                    boolean attached = container != null && container.isAttachedToWindow();
                    boolean shown = attached && container.isShown();
                    boolean rectOk = shown && container.getGlobalVisibleRect(rect);
                    // Window focus is deliberately not required: while another
                    // screen is on top the camera window still holds the overlay,
                    // so returning to it shows the pick without a camera frame.
                    visible = attached && shown && rectOk;
                }
                if (sLastTickVisible == null || sLastTickVisible != visible) {
                    sLastTickVisible = visible;
                    log("camera preview visible=" + visible);
                }
                if (visible) {
                    if (!sOverlayShown && (sPendingBitmap != null || sPendingVideoThumb != null)) {
                        log("tick re-showing overlay");
                        showPreviewOverlay();
                    }
                } else {
                    if (sOverlayShown) log("tick hiding overlay");
                    removePreviewOverlay();
                }
            }
            if (cameraOpen) MAIN.postDelayed(this, 350);
        }
    };

    /** The camera's view model was cleared: the camera screen is closing. */
    public static void onCameraClosed() {
        final File videoFile;
        final File videoSource;
        synchronized (InstantsGalleryHelper.class) {
            sCameraSession++;
            sPickId++;
            cameraOpen = false;
            // A pick only belongs to its own camera session.
            sVideoProcessing = false;
            sPendingBitmap = null;
            videoFile = sPendingVideoFile;
            videoSource = sPendingVideoSource;
            sPendingVideoFile = null;
            sPendingVideoThumb = null;
            sPendingVideoSource = null;
            sArmedSession = -1;
            sArmedPickId = -1;
        }
        MAIN.removeCallbacks(VISIBILITY_TICK);
        log("camera closed");
        sFrameZoom = 1f;
        sFramePanX = 0f;
        sFramePanY = 0f;
        removeGalleryButton();
        refreshGalleryButtonState();
        MAIN.post(() -> {
            removePreviewOverlay();
            deletePickedFile(videoFile);
            if (videoSource != null && !videoSource.equals(videoFile)) {
                deletePickedFile(videoSource);
            }
        });
    }

    /**
     * The preview overlay is removed the moment the camera's container leaves
     * the window — the same instant the camera's own buttons (flash, flip)
     * disappear with the camera screen.
     */
    private static void watchCameraContainer() {
        Activity activity = cameraActivity();
        if (activity == null) return;
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        final View container = viewfinderContainer(content);
        if (container == null) return;
        if (watchedContainer.get() == container) return;
        container.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                // Camera screen re-attached (back from another screen inside the
                // same activity): put the pending preview back right away.
                if (cameraOpen && (sPendingBitmap != null || sPendingVideoThumb != null)) {
                    MAIN.post(() -> {
                        if (cameraOpen && !sOverlayShown
                                && (sPendingBitmap != null || sPendingVideoThumb != null)) {
                            showPreviewOverlay();
                        }
                    });
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                log("camera container detached");
                removePreviewOverlay();
            }
        });
        watchedContainer = new WeakReference<>(container);
    }

    /**
     * Adds the gallery button in the camera header's icon slot, one left of the
     * archive icon. The header is compose-drawn, so the button is a plain view
     * placed by measured margins — but only while a live camera preview exists,
     * so the other Instants screens never get one.
     */
    private static void ensureGalleryButton(final int attemptsLeft) {
        MAIN.post(() -> {
            Activity activity = cameraActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            View content = activity.findViewById(android.R.id.content);
            if (!(content instanceof FrameLayout)) return;
            FrameLayout root = (FrameLayout) content;
            watchCameraContainer();

            View existing = root.findViewById(BUTTON_ID);
            if (existing instanceof ImageButton) {
                button = (ImageButton) existing;
                refreshGalleryButtonState();
                return;
            }
            // The button lives on the top layer (content root) and is placed at
            // the viewfinder's top-right corner from its visible rect; the
            // preview's own container sits under the compose layer, so a child
            // of it would be covered. The preview appears a few frames after
            // the view model is created, so poll briefly.
            View surface = findPreviewSurface(root, 0);
            if (surface == null) {
                if (cameraOpen && attemptsLeft > 0) {
                    MAIN.postDelayed(() -> ensureGalleryButton(attemptsLeft - 1), 100);
                }
                return;
            }

            ImageButton gallery = new ImageButton(activity);
            gallery.setId(BUTTON_ID);
            int descId = resolveId("piko_instants_gallery_desc", "string");
            gallery.setContentDescription(descId != 0
                    ? activity.getString(descId) : "Open gallery");
            int icon = resolveId("piko_instants_gallery_icon", "drawable");
            gallery.setImageResource(icon != 0 ? icon : android.R.drawable.ic_menu_gallery);
            gallery.setScaleType(ImageButton.ScaleType.CENTER_INSIDE);
            gallery.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12));
            // Header style: bare white glyph with a round ripple, like the
            // archive button next to it (no dark disc).
            android.graphics.drawable.ShapeDrawable disc = new android.graphics.drawable.ShapeDrawable(
                    new android.graphics.drawable.shapes.OvalShape());
            disc.getPaint().setColor(0x00000000);
            android.graphics.drawable.ShapeDrawable mask = new android.graphics.drawable.ShapeDrawable(
                    new android.graphics.drawable.shapes.OvalShape());
            mask.getPaint().setColor(0xFFFFFFFF);
            gallery.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x4DFFFFFF), disc, mask));
            gallery.setOnClickListener(v -> onHeaderButtonClicked());

            int size = dp(activity, 48);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size);
            positionInHeader(activity, root, params);
            root.addView(gallery, params);
            button = gallery;
            layoutListener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b,
                                           int ol, int ot, int or, int ob) {
                    ImageButton current = button;
                    if (current == null) return;
                    ViewGroup.LayoutParams lp = current.getLayoutParams();
                    if (lp instanceof FrameLayout.LayoutParams) {
                        positionInHeader(current.getContext(), (View) v, (FrameLayout.LayoutParams) lp);
                        current.setLayoutParams(lp);
                    }
                }
            };
            root.addOnLayoutChangeListener(layoutListener);
            refreshGalleryButtonState();
            log("gallery button added in the header");
        });
    }

    private static View.OnLayoutChangeListener layoutListener;

    /**
     * Dims and disables the header gallery button while the picker cannot be
     * used (a picked video is being prepared), so the blocked state is visible.
     */
    private static void refreshGalleryButtonState() {
        MAIN.post(() -> {
            ImageButton b = button;
            if (b == null) return;
            boolean enabled = galleryUploadEnabled() && !sVideoProcessing;
            b.setEnabled(enabled);
            b.setAlpha(enabled ? 1f : 0.4f);
        });
    }

    /**
     * Places the button in the header row as a sibling of the archive button:
     * the row sits one 48dp button plus a 4dp gap above the camera container,
     * and the archive button is 4dp inside the right edge, so this lands one
     * 48dp slot + 8dp gap to its left.
     */
    private static void positionInHeader(Context context, View root, FrameLayout.LayoutParams params) {
        View container = viewfinderContainer(root);
        if (container == null) return;
        android.graphics.Rect cont = new android.graphics.Rect();
        if (!container.getGlobalVisibleRect(cont) || cont.width() <= 0) return;
        int[] rootPos = new int[2];
        root.getLocationInWindow(rootPos);
        int size = params.width;
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.topMargin = cont.top - rootPos[1] - dp(context, 48) - dp(context, 4);
        params.leftMargin = cont.right - rootPos[0] - dp(context, 4) - size * 2 - dp(context, 8);
    }

    /**
     * The squircle cutout's rect, derived from the camera container. The
     * viewfinder itself is compose-drawn (its id only exists as an
     * accessibility node, not a real view), so its geometry is computed from
     * the container: a square inset 16dp horizontally, starting 116.6dp below
     * the container top — the layout Instagram renders (measured on device).
     */
    private static android.graphics.Rect viewfinderRect(View root) {
        try {
            int id = root.getContext().getResources().getIdentifier(
                    "camera_container_view", "id", root.getContext().getPackageName());
            if (id != 0) {
                View container = root.findViewById(id);
                if (container != null) {
                    android.graphics.Rect base = new android.graphics.Rect();
                    if (container.getGlobalVisibleRect(base) && base.width() > 0 && base.height() > 0) {
                        // Cutout geometry as a fraction of the container (measured
                        // on device: 1080x1440 container, 996px square, 42px in,
                        // 306px down), so it scales with the container on any
                        // screen size instead of fixed dp values.
                        int side = Math.round(Math.min(base.width() * 0.9222f,
                                base.height() * 0.6917f));
                        int left = base.left + Math.round(base.width() * 0.0389f);
                        int top = base.top + Math.round(base.height() * 0.2125f);
                        if (side <= 0) return null;
                        return new android.graphics.Rect(left, top, left + side, top + side);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        View surface = findPreviewSurface(root, 0);
        if (surface == null) return null;
        android.graphics.Rect rect = new android.graphics.Rect();
        return surface.getGlobalVisibleRect(rect) ? rect : null;
    }

    private static void removeGalleryButton() {
        MAIN.post(() -> {
            ImageButton b = button;
            button = null;
            if (layoutListener != null) {
                Activity activity = cameraActivity();
                View content = activity != null ? activity.findViewById(android.R.id.content) : null;
                if (content != null) content.removeOnLayoutChangeListener(layoutListener);
                layoutListener = null;
            }
            if (b == null) return;
            View parent = (View) b.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(b);
                log("gallery button removed");
            }
        });
    }

    private static final String PREVIEW_TAG = "melo_instants_preview";

    /**
     * Draws the picked image (or video) inside the camera's viewfinder area, so
     * it is clear what the next shutter press will post. Tapping flash or flip
     * clears the pick.
     */
    /** Clears the pending pick and takes its preview away. */
    private static void clearPendingPick() {
        synchronized (InstantsGalleryHelper.class) {
            sPickId++;
            sVideoProcessing = false;
            sPendingBitmap = null;
            sArmedSession = -1;
            sArmedPickId = -1;
        }
        removePreviewOverlay();
        discardPendingVideoFiles();
        refreshGalleryButtonState();
        log("pick cleared from a camera button");
    }

    /** Deletes a temporary file created by the pick flow (never user media). */
    private static void deletePickedFile(File file) {
        if (file == null) return;
        if (!file.getName().startsWith("picked_")) return;
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /** Drops the pending video and deletes the temporary files it owned. */
    private static void discardPendingVideoFiles() {
        final File file;
        final File source;
        synchronized (InstantsGalleryHelper.class) {
            file = sPendingVideoFile;
            source = sPendingVideoSource;
            sPendingVideoFile = null;
            sPendingVideoSource = null;
            sPendingVideoThumb = null;
        }
        deletePickedFile(file);
        if (source != null && !source.equals(file)) deletePickedFile(source);
    }

    /**
     * While a pick is pending, taps on the flash and flip buttons clear the
     * pick instead of running their own action: invisible tap areas sit over
     * exactly those two button spots. With no pick they are gone, so the
     * buttons behave normally.
     */
    private static void addCaptureRowClosers(Activity activity, FrameLayout root,
                                             ViewGroup container, int[] rootPos) {
        // Same numbers the camera screen uses itself (verified in its compose
        // code): 56dp round buttons, offset exactly -106dp and +106dp from the
        // screen centre, on a row anchored ~166dp above the screen's bottom.
        int size = dp(activity, 56);
        int centerX = root.getWidth() / 2;
        int centerY = root.getHeight() - dp(activity, 166);
        int[] centers = {centerX - dp(activity, 106), centerX + dp(activity, 106)};
        for (int x : centers) {
            View tap = new View(activity);
            tap.setTag(PREVIEW_TAG);
            tap.setClickable(true);
            tap.setOnClickListener(v -> clearPendingPick());
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
            lp.leftMargin = x - size / 2;
            lp.topMargin = centerY - size / 2;
            root.addView(tap, lp);
        }
        log("capture-row close taps added");
    }

    /** The squircle container (camera_container_view), or null. */
    private static View viewfinderContainer(View root) {
        try {
            int id = root.getContext().getResources().getIdentifier(
                    "camera_container_view", "id", root.getContext().getPackageName());
            if (id != 0) return root.findViewById(id);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void showPreviewOverlay() {
        Activity activity = cameraActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Bitmap pending = sPendingBitmap != null ? sPendingBitmap : sPendingVideoThumb;
        if (pending == null) return;
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout)) return;
        FrameLayout root = (FrameLayout) content;

        removePreviewOverlay();
        // Behind Instagram's own cutout: the preview goes into the camera
        // container, above the live feed but below the compose layer, so the
        // app's own squircle mask clips it — on any screen size or density.
        View containerView = viewfinderContainer(root);
        if (!(containerView instanceof ViewGroup)) {
            log("no camera container for the preview overlay");
            return;
        }
        ViewGroup container = (ViewGroup) containerView;
        // The cutout's position inside the preview view (same fractions the
        // viewfinder uses), so the image is framed to the visible squircle.
        int[] cut = cutoutInContainer(container);
        ImageView preview = new ImageView(activity);
        preview.setTag(PREVIEW_TAG);
        preview.setImageBitmap(pending);
        preview.setBackgroundColor(0xFF000000);
        if (cut != null) {
            preview.setScaleType(ImageView.ScaleType.MATRIX);
            applyFramingMatrix(preview, pending.getWidth(), pending.getHeight(), cut);
        } else {
            preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        }

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        int insertAt = container.getChildCount();
        for (int i = 0; i < container.getChildCount(); i++) {
            String name = container.getResources().getResourceEntryName(container.getChildAt(i).getId());
            if ("camera_view".equals(name) || "focus_view".equals(name)) insertAt = i + 1;
        }
        container.addView(preview, Math.min(insertAt, container.getChildCount()), params);
        sOverlayShown = true;
        log("preview overlay added to the camera container (behind the cutout)");

        // The flash and flip buttons close the pick while it is pending.
        int[] rootPos = new int[2];
        root.getLocationInWindow(rootPos);
        addCaptureRowClosers(activity, root, container, rootPos);

        // While a picked video is still being converted, show a loading state
        // and block the shutter so nothing is captured mid-conversion.
        if (sVideoProcessing) {
            int blockSize = dp(activity, 92);
            View shutterBlock = new View(activity);
            shutterBlock.setTag(PREVIEW_TAG);
            shutterBlock.setClickable(true);
            shutterBlock.setOnClickListener(v -> { });
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(blockSize, blockSize);
            blp.leftMargin = root.getWidth() / 2 - blockSize / 2;
            blp.topMargin = root.getHeight() - dp(activity, 166) - blockSize / 2;
            root.addView(shutterBlock, blp);
            if (cut != null) {
                android.graphics.Rect contRect = new android.graphics.Rect();
                if (container.getGlobalVisibleRect(contRect)) {
                    int cutCx = contRect.left - rootPos[0] + cut[0] + cut[2] / 2;
                    int cutCy = contRect.top - rootPos[1] + cut[1] + cut[2] / 2;
                    android.widget.ProgressBar spinner = new android.widget.ProgressBar(activity);
                    spinner.setTag(PREVIEW_TAG);
                    int spinnerSize = dp(activity, 48);
                    FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(spinnerSize, spinnerSize);
                    plp.leftMargin = cutCx - spinnerSize / 2;
                    plp.topMargin = cutCy - spinnerSize / 2 - dp(activity, 12);
                    root.addView(spinner, plp);
                    android.widget.TextView label = new android.widget.TextView(activity);
                    label.setTag(PREVIEW_TAG);
                    int labelId = resolveId("piko_instants_video_processing", "string");
                    label.setText(labelId != 0
                            ? activity.getString(labelId) : "Preparing video\u2026");
                    label.setTextColor(0xFFFFFFFF);
                    label.setTextSize(14);
                    FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tlp.leftMargin = Math.max(0, cutCx - dp(activity, 70));
                    tlp.topMargin = cutCy + dp(activity, 28);
                    root.addView(label, tlp);

                }
            }
        }

        // A picked video plays live in a loop over the thumbnail.
        if (sPendingBitmap == null && cut != null && sPendingVideoSource != null) {
            addLiveVideoPreview(activity, container, insertAt + 1, cut, sPendingVideoSource);
        }

        // Framing: the preview sits under the compose layer, so one-finger drag
        // and tap-to-reset are caught by a transparent view on the top layer
        // over the cutout's own rect.
        if (cut != null && sPendingBitmap != null) {
            // Framing applies to photos; a picked video is published as-is.
            sPreviewView = preview;
            sCutoutRect = cut;
            android.graphics.Rect cont = new android.graphics.Rect();
            if (container.getGlobalVisibleRect(cont)) {
                FrameLayout.LayoutParams touchParams = new FrameLayout.LayoutParams(cut[2], cut[2]);
                touchParams.leftMargin = cont.left - rootPos[0] + cut[0];
                touchParams.topMargin = cont.top - rootPos[1] + cut[1];
                View touch = new View(activity);
                touch.setTag(PREVIEW_TAG);
                attachFramingGestures(touch, preview, cut);
                root.addView(touch, touchParams);
            }
        }
    }

    /** Looping muted playback of the picked video, sized to the cutout square. */
    private static void addLiveVideoPreview(Activity activity, ViewGroup container, int insertAt,
                                            int[] cut, final File source) {
        try {
            int rotation = (int) parseLong(sPendingVideoRotation);
            boolean rotated = rotation == 90 || rotation == 270;
            int dw = rotated ? sPendingVideoH : sPendingVideoW;
            int dh = rotated ? sPendingVideoW : sPendingVideoH;
            if (dw <= 0 || dh <= 0) return;
            int side = cut[2];
            // Centre crop inside the square: the texture is stretched to the
            // view, so scale its longer side back down to cover the square.
            float min = Math.min(dw, dh);
            float fx = dw / min;
            float fy = dh / min;
            android.graphics.Matrix matrix = new android.graphics.Matrix();
            matrix.setScale(fx, fy);
            matrix.postTranslate(side * (1f - fx) / 2f, side * (1f - fy) / 2f);

            android.view.TextureView texture = new android.view.TextureView(activity);
            texture.setTag(PREVIEW_TAG);
            texture.setTransform(matrix);
            texture.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture surface, int w, int h) {
                    android.media.MediaPlayer player = null;
                    android.view.Surface playerSurface = null;
                    try {
                        player = new android.media.MediaPlayer();
                        player.setDataSource(source.getAbsolutePath());
                        playerSurface = new android.view.Surface(surface);
                        player.setSurface(playerSurface);
                        player.setLooping(true);
                        player.setVolume(0f, 0f);
                        player.prepare();
                        player.start();
                        sPreviewPlayer = player;
                        sPreviewSurface = playerSurface;
                        player = null;
                        playerSurface = null;
                        log("live video preview started");
                    } catch (Throwable t) {
                        if (player != null) {
                            try {
                                player.release();
                            } catch (Throwable ignored) {
                            }
                        }
                        if (playerSurface != null) playerSurface.release();
                        log("live video preview failed", t);
                    }
                }

                @Override
                public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture surface, int w, int h) {
                }

                @Override
                public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture surface) {
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture surface) {
                }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(side, side);
            lp.leftMargin = cut[0];
            lp.topMargin = cut[1];
            container.addView(texture, Math.min(insertAt, container.getChildCount()), lp);
            sPreviewTexture = texture;
        } catch (Throwable t) {
            log("live video preview add failed", t);
        }
    }

    private static void releaseVideoPreview() {
        android.media.MediaPlayer player = sPreviewPlayer;
        sPreviewPlayer = null;
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
            try {
                player.release();
            } catch (Throwable ignored) {
            }
        }
        android.view.Surface surface = sPreviewSurface;
        sPreviewSurface = null;
        if (surface != null) {
            try {
                surface.release();
            } catch (Throwable ignored) {
            }
        }
        sPreviewTexture = null;
    }

    private static int[] cutoutInContainer(View container) {
        android.graphics.Rect cont = new android.graphics.Rect();
        if (!container.getGlobalVisibleRect(cont) || cont.width() <= 0 || cont.height() <= 0) return null;
        android.graphics.Rect cut = viewfinderRect(container);
        if (cut == null || cut.width() <= 0) return null;
        return new int[]{cut.left - cont.left, cut.top - cont.top, cut.width()};
    }

    /**
     * Fits the bitmap over the cutout window with a centre crop, then applies
     * the framing zoom and pan, clamped so the image always covers the
     * window. Same numbers are used on publish to crop the full-size photo.
     */
    private static void applyFramingMatrix(ImageView preview, int bw, int bh, int[] cut) {
        float side = cut[2];
        float k = Math.max(side / bw, side / bh) * sFrameZoom;
        float ox = side * (0.5f + sFramePanX) - k * bw / 2f;
        float oy = side * (0.5f + sFramePanY) - k * bh / 2f;
        ox = Math.max(side - k * bw, Math.min(0f, ox));
        oy = Math.max(side - k * bh, Math.min(0f, oy));
        sFramePanX = (ox + k * bw / 2f) / side - 0.5f;
        sFramePanY = (oy + k * bh / 2f) / side - 0.5f;
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale(k, k);
        matrix.postTranslate(cut[0] + ox, cut[1] + oy);
        preview.setImageMatrix(matrix);
    }

    private static void resetFraming() {
        sFrameZoom = 1f;
        sFramePanX = 0f;
        sFramePanY = 0f;
        ImageView preview = sPreviewView;
        if (preview != null && preview.getDrawable() != null) {
            android.graphics.drawable.Drawable d = preview.getDrawable();
            int bw = d.getIntrinsicWidth();
            int bh = d.getIntrinsicHeight();
            if (bw > 0 && bh > 0 && sCutoutRect != null) {
                applyFramingMatrix(preview, bw, bh, sCutoutRect);
                log("framing reset");
            }
        }
    }

    /** Max framing zoom: enough to crop into a photo, never past pixel mush. */
    private static final float MAX_FRAME_ZOOM = 4f;

    /**
     * Frames the photo: one-finger drag pans, two-finger pinch zooms (and
     * pans with the moving focus), a tap (or double tap) resets it.
     */
    private static void attachFramingGestures(final View touch, final ImageView preview, final int[] cut) {
        final android.view.GestureDetector taps = new android.view.GestureDetector(touch.getContext(),
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        resetFraming();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        resetFraming();
                        return true;
                    }
                });
        final android.view.ScaleGestureDetector pinch =
                new android.view.ScaleGestureDetector(touch.getContext(),
                        new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            private float lastFocusX = Float.NaN;
                            private float lastFocusY = Float.NaN;

                            @Override
                            public boolean onScaleBegin(android.view.ScaleGestureDetector detector) {
                                lastFocusX = detector.getFocusX();
                                lastFocusY = detector.getFocusY();
                                return true;
                            }

                            @Override
                            public boolean onScale(android.view.ScaleGestureDetector detector) {
                                float side = cut[2];
                                float oldZoom = sFrameZoom;
                                float newZoom = Math.max(1f, Math.min(MAX_FRAME_ZOOM,
                                        oldZoom * detector.getScaleFactor()));
                                // Zoom around the pinch focus: the image point under
                                // the fingers stays under them.
                                float u = detector.getFocusX() / side - 0.5f;
                                float v = detector.getFocusY() / side - 0.5f;
                                if (newZoom != oldZoom) {
                                    float factor = newZoom / oldZoom;
                                    sFramePanX = u * (1f - factor) + factor * sFramePanX;
                                    sFramePanY = v * (1f - factor) + factor * sFramePanY;
                                    sFrameZoom = newZoom;
                                }
                                // Two fingers moving together pan the image too.
                                if (!Float.isNaN(lastFocusX) && !Float.isNaN(lastFocusY)) {
                                    sFramePanX += (detector.getFocusX() - lastFocusX) / side;
                                    sFramePanY += (detector.getFocusY() - lastFocusY) / side;
                                }
                                lastFocusX = detector.getFocusX();
                                lastFocusY = detector.getFocusY();
                                applyFramingToPreview(preview, cut);
                                return true;
                            }
                        });
        touch.setOnTouchListener(new View.OnTouchListener() {
            private float lastX, lastY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                taps.onTouchEvent(event);
                pinch.onTouchEvent(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        lastX = event.getX();
                        lastY = event.getY();
                        dragging = true;
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        dragging = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (dragging && event.getPointerCount() == 1 && !pinch.isInProgress()) {
                            float x = event.getX();
                            float y = event.getY();
                            sFramePanX += (x - lastX) / cut[2];
                            sFramePanY += (y - lastY) / cut[2];
                            lastX = x;
                            lastY = y;
                            applyFramingToPreview(preview, cut);
                        }
                        break;
                    case MotionEvent.ACTION_POINTER_UP:
                        // Lifting one finger of a pinch: keep panning with the
                        // remaining finger from its current position.
                        int keep = event.getActionIndex() == 0 ? 1 : 0;
                        if (event.getPointerCount() > keep) {
                            lastX = event.getX(keep);
                            lastY = event.getY(keep);
                            dragging = true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
    }

    private static void applyFramingToPreview(ImageView preview, int[] cut) {
        android.graphics.drawable.Drawable d = preview.getDrawable();
        if (d != null) {
            applyFramingMatrix(preview, d.getIntrinsicWidth(), d.getIntrinsicHeight(), cut);
        }
    }

    private static void removePreviewOverlay() {
        sOverlayShown = false;
        releaseVideoPreview();
        Activity activity = cameraActivity();
        if (activity == null) return;
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) content;
        removeTagged(root);
        View container = viewfinderContainer(root);
        if (container instanceof ViewGroup) removeTagged((ViewGroup) container);
        sPreviewView = null;
    }

    private static void removeTagged(ViewGroup parent) {
        for (int i = parent.getChildCount() - 1; i >= 0; i--) {
            View child = parent.getChildAt(i);
            if (PREVIEW_TAG.equals(child.getTag())) parent.removeViewAt(i);
        }
    }

    private static View findPreviewSurface(View view, int depth) {
        if (depth > 24) return null;
        if (view instanceof android.view.TextureView || view instanceof android.view.SurfaceView) {
            if (view.getWidth() > 0 && view.getHeight() > 0) return view;
        }
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = findPreviewSurface(group.getChildAt(i), depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static Activity getActivity() {
        return activityRef.get();
    }

    /** Called from the injected header button when it is pressed. */
    public static void onHeaderButtonClicked() {
        log("header button clicked");
        if (!galleryUploadEnabled()) return;
        if (sVideoProcessing) {
            log("picker not opened: video conversion in progress");
            return;
        }
        Activity activity = activityRef.get();
        if (activity == null) {
            log("no activity; picker not opened");
            return;
        }
        try {
            activity.getFragmentManager()
                    .beginTransaction()
                    .add(new InstantsGalleryPicker(), "melo_instants_picker")
                    .commitAllowingStateLoss();
        } catch (Throwable t) {
            log("unable to attach picker fragment", t);
        }
    }

    /**
     * A picked image or video is decoded off the UI thread and kept as the
     * pending media for the next shutter press.
     */
    public static void handlePickedUri(final Context context, final Uri uri) {
        if (sVideoProcessing) {
            log("pick ignored: video conversion in progress");
            return;
        }
        final int session = sCameraSession;
        final int pickId = ++sPickId;
        new Thread(() -> {
            try {
                if (!isCurrentPick(session, pickId)) return;
                String type = context.getContentResolver().getType(uri);
                if (type != null && type.startsWith("video/")) {
                    loadVideo(context, uri, session, pickId);
                    return;
                }
                Bitmap bitmap = decodeImage(context, uri);
                if (bitmap == null) {
                    log("picked image could not be decoded");
                    return;
                }
                final File[] replacedVideos = new File[2];
                synchronized (InstantsGalleryHelper.class) {
                    if (!isCurrentPick(session, pickId)) {
                        log("stale picked image ignored");
                        return;
                    }
                    replacedVideos[0] = sPendingVideoFile;
                    replacedVideos[1] = sPendingVideoSource;
                    sPendingVideoFile = null;
                    sPendingVideoSource = null;
                    sPendingVideoThumb = null;
                    sPendingBitmap = bitmap;
                    sArmedSession = session;
                    sArmedPickId = pickId;
                }
                deletePickedFile(replacedVideos[0]);
                if (replacedVideos[1] != null && !replacedVideos[1].equals(replacedVideos[0])) {
                    deletePickedFile(replacedVideos[1]);
                }
                log("picked image " + bitmap.getWidth() + "x" + bitmap.getHeight());
                // Only an accepted new photo starts unframed; a rejected
                // pick or a re-shown preview keeps the current framing.
                MAIN.post(() -> {
                    if (!isCurrentPick(session, pickId)) return;
                    resetFraming();
                    showPreviewOverlay();
                });
            } catch (Throwable t) {
                log("handling picked uri failed", t);
            }
        }, "MeloInstantsPick").start();
    }

    /** Whether an in-flight pick still belongs to the open camera and is newest. */
    private static boolean isCurrentPick(int session, int pickId) {
        return cameraOpen && sCameraSession == session && sPickId == pickId;
    }

    /** Longest side a picked image is decoded to (aspect kept). */
    private static final int MAX_IMAGE_SIDE = 1440;
    /** Hard cap on the local cache copy of a picked video. */
    private static final long MAX_PICK_VIDEO_BYTES = 256L * 1024 * 1024;

    /**
     * Copies a picked video into the app's cache and records its size, so the
     * capture pipeline can work from it like it works from a recording.
     */
    /** Duration reported by the provider for a picked video, or 0 if unknown. */
    private static long readUriDuration(Context context, Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            return parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Throwable t) {
            return 0L;
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void loadVideo(Context context, Uri uri, int session, int pickId) {
        File out = null;
        boolean committed = false;
        try {
            long maxDuration = maxVideoDurationMs();
            // Check duration before copying anything into the cache, so an
            // over-long selection never writes its bytes to local storage.
            long earlyDuration = readUriDuration(context, uri);
            if (earlyDuration > maxDuration) {
                log("picked video too long: " + earlyDuration + "ms (max " + maxDuration + ")");
                showTooLongToast(context, maxDuration);
                return;
            }
            if (!isCurrentPick(session, pickId)) {
                log("stale picked video ignored");
                return;
            }
            // External cache keeps the file inspectable via adb while debugging.
            File base = context.getExternalCacheDir() != null
                    ? context.getExternalCacheDir()
                    : context.getCacheDir();
            File dir = new File(base, "instants_gallery");
            if (!dir.exists() && !dir.mkdirs()) {
                log("video cache dir unavailable");
                return;
            }
            out = new File(dir, "picked_" + System.currentTimeMillis() + ".mp4");
            try (java.io.InputStream in = context.getContentResolver().openInputStream(uri);
                 java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                if (in == null) throw new IllegalStateException("no stream for " + uri);
                byte[] buffer = new byte[64 * 1024];
                int read;
                long copied = 0;
                // -1 is the only end-of-stream marker: stopping on a short read
                // would truncate the file and break playback.
                while ((read = in.read(buffer)) != -1) {
                    // Stop copying once the pick was cleared, replaced or the
                    // camera closed, and cap what a provider can write.
                    if (!isCurrentPick(session, pickId)) {
                        log("copy aborted: pick no longer current");
                        return;
                    }
                    copied += read;
                    if (copied > MAX_PICK_VIDEO_BYTES) {
                        log("picked video too large: " + copied + " bytes");
                        showVideoTooLargeToast(context);
                        return;
                    }
                    os.write(buffer, 0, read);
                }
            }
            if (!isCurrentPick(session, pickId)) {
                log("copy aborted: pick no longer current");
                return;
            }

            long durationMs = 0;
            int width = 0;
            int height = 0;
            Bitmap thumb = null;
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(out.getAbsolutePath());
                durationMs = parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                // Dimensions exactly as stored in the file (pre-rotation), which
                // is the convention the camera's recorder reports to the pipeline.
                width = (int) parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                height = (int) parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                thumb = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (thumb == null) {
                    thumb = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST);
                }
            } finally {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                }
            }

            if (durationMs > maxDuration) {
                log("picked video too long: " + durationMs + "ms (max " + maxDuration + ")");
                showTooLongToast(context, maxDuration);
                return;
            }
            if (!isCurrentPick(session, pickId)) {
                log("stale picked video ignored");
                return;
            }
            if (thumb == null) {
                // An armed video must always have a visible preview.
                log("video frame unavailable; pick rejected");
                showVideoUnusableToast(context);
                return;
            }

            // Instagram's instant pipeline is built for its own H.264
            // recordings; HEVC/AV1 sources upload as corrupted frames. Convert
            // any track that is not H.264 before handing it over.
            String codec = probeCodec(out);
            boolean needsTranscode = !MediaFormat.MIMETYPE_VIDEO_AVC.equals(codec);
            if (needsTranscode) {
                // New selection accepted: from here it replaces the previous
                // one, and until conversion finishes only the loading state is
                // active (the shutter is blocked, no pending file is usable).
                final File[] replacedVideos = new File[2];
                synchronized (InstantsGalleryHelper.class) {
                    if (!isCurrentPick(session, pickId)) {
                        log("stale picked video ignored");
                        return;
                    }
                    replacedVideos[0] = sPendingVideoFile;
                    replacedVideos[1] = sPendingVideoSource;
                    sPendingVideoFile = null;
                    sPendingVideoSource = null;
                    sPendingBitmap = null;
                    sPendingVideoThumb = thumb;
                    sArmedSession = -1;
                    sArmedPickId = -1;
                    sVideoProcessing = true;
                }
                refreshGalleryButtonState();
                deletePickedFile(replacedVideos[0]);
                if (replacedVideos[1] != null && !replacedVideos[1].equals(replacedVideos[0])) {
                    deletePickedFile(replacedVideos[1]);
                }
                MAIN.post(() -> {
                    if (isCurrentPick(session, pickId)) showPreviewOverlay();
                });

                File converted = new File(dir, "picked_" + System.currentTimeMillis() + "_h264.mp4");
                long rotated = parseLong(readRotation(out));
                boolean ok = InstantsVideoTranscoder.transcode(out, converted, (int) rotated);
                log("transcode " + codec + " -> h264: " + ok);
                if (ok && converted.length() > 0) {
                    deletePickedFile(out);
                    out = converted;
                    // Dimensions of the file actually handed over; keep the
                    // source dimensions only if the new file reports none.
                    String[] transcoded = readSize(out);
                    int newWidth = (int) parseLong(transcoded[0]);
                    int newHeight = (int) parseLong(transcoded[1]);
                    if (newWidth > 0 && newHeight > 0) {
                        width = newWidth;
                        height = newHeight;
                    }
                    codec = "h264-transcoded";
                } else {
                    // Never arm the unconverted source: it uploads corrupted.
                    deletePickedFile(converted);
                    log("video conversion failed; pick ignored");
                    synchronized (InstantsGalleryHelper.class) {
                        if (isCurrentPick(session, pickId)) {
                            sVideoProcessing = false;
                            sArmedSession = -1;
                            sArmedPickId = -1;
                        }
                    }
                    refreshGalleryButtonState();
                    if (isCurrentPick(session, pickId)) {
                        discardPendingVideoFiles();
                        MAIN.post(InstantsGalleryHelper::removePreviewOverlay);
                    }
                    showConvertFailedToast(context);
                    return;
                }
            }

            // Ready: preview, pending file and dimensions become active together.
            final String finalRotation = readRotation(out);
            final File[] staleVideos = new File[2];
            synchronized (InstantsGalleryHelper.class) {
                if (!isCurrentPick(session, pickId)) {
                    log("stale picked video ignored before commit");
                    return;
                }
                staleVideos[0] = sPendingVideoFile;
                staleVideos[1] = sPendingVideoSource;
                sPendingBitmap = null;
                sPendingVideoThumb = thumb;
                sPendingVideoRotation = finalRotation;
                sPendingVideoW = width;
                sPendingVideoH = height;
                sPendingVideoFile = out;
                sPendingVideoSource = out;
                sVideoProcessing = false;
                sArmedSession = session;
                sArmedPickId = pickId;
                committed = true;
            }
            refreshGalleryButtonState();
            if (staleVideos[0] != null && !staleVideos[0].equals(out)) deletePickedFile(staleVideos[0]);
            if (staleVideos[1] != null && !staleVideos[1].equals(out)
                    && !staleVideos[1].equals(staleVideos[0])) {
                deletePickedFile(staleVideos[1]);
            }
            MAIN.post(() -> {
                if (!isCurrentPick(session, pickId)) return;
                if (needsTranscode) removePreviewOverlay();
                showPreviewOverlay();
            });
            log("picked video " + width + "x" + height + " " + durationMs + "ms"
                    + " " + out.length() + " bytes"
                    + " codec=" + codec);
        } catch (Throwable t) {
            log("video load failed", t);
            synchronized (InstantsGalleryHelper.class) {
                if (isCurrentPick(session, pickId)) {
                    sVideoProcessing = false;
                    sArmedSession = -1;
                    sArmedPickId = -1;
                }
            }
            refreshGalleryButtonState();
            if (isCurrentPick(session, pickId)) {
                discardPendingVideoFiles();
                MAIN.post(InstantsGalleryHelper::removePreviewOverlay);
            }
        } finally {
            // Any temp file we did not hand off stays ours to delete; a
            // committed video is now owned by the pending pick lifecycle.
            if (!committed) deletePickedFile(out);
        }
    }

    private static void showVideoTooLargeToast(final Context context) {
        showToastFor(context, "piko_instants_video_too_large",
                "This video is too large to upload as an Instant. Pick another video.");
    }

    private static void showVideoUnusableToast(final Context context) {
        showToastFor(context, "piko_instants_video_unusable",
                "Couldn't read this video. Pick another video.");
    }

    private static void showToastFor(final Context context, final String stringName,
                                     final String fallback) {
        MAIN.post(() -> {
            try {
                int id = resolveId(stringName, "string");
                String message = id != 0 ? context.getString(id) : fallback;
                android.widget.Toast.makeText(context.getApplicationContext(), message,
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                log("toast failed", t);
            }
        });
    }

    private static void showConvertFailedToast(final Context context) {
        MAIN.post(() -> {
            try {
                int id = resolveId("piko_instants_video_convert_failed", "string");
                String message = id != 0
                        ? context.getString(id)
                        : "Couldn't convert this video to a supported format. Pick another video.";
                android.widget.Toast.makeText(context.getApplicationContext(), message,
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                log("convert-failed toast failed", t);
            }
        });
    }

    /** Tells the user the pick was refused and the previous one is still active. */
    private static void showTooLongToast(final Context context, final long limitMs) {
        final String limit = limitMs % 1000 == 0
                ? String.valueOf(limitMs / 1000)
                : String.format(java.util.Locale.US, "%.1f", limitMs / 1000.0);
        MAIN.post(() -> {
            try {
                int id = resolveId("piko_instants_video_too_long", "string");
                String message = id != 0
                        ? context.getString(id, limit)
                        : "Video is longer than the " + limit
                        + " second Instants limit. Your previous selection was kept.";
                android.widget.Toast.makeText(context.getApplicationContext(), message,
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                log("too-long toast failed", t);
            }
        });
    }

    /** 6.5s by default; up to 60s when the Melo setting allows long Instants. */
    private static long maxVideoDurationMs() {
        try {
            Context context = appContext();
            if (context != null
                    && app.morphe.extension.crimera.sharedPreference.SharedPref.getBooleanPref(
                            app.morphe.extension.instagram.settings.Settings.INSTANTS_ALLOW_LONG_VIDEOS)
                    && app.morphe.extension.instagram.settings.preference.Helper
                            .isInstantsLongAcknowledged(context)) {
                return MAX_VIDEO_DURATION_LONG_MS;
            }
        } catch (Throwable ignored) {
        }
        return MAX_VIDEO_DURATION_MS;
    }

    /** Rotation metadata of a video file, as degrees. */
    private static String readRotation(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** {width, height} metadata of a video file. */
    private static String[] readSize(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            return new String[]{
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
            };
        } catch (Throwable t) {
            return new String[]{null, null};
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** MIME type of the first video track, e.g. "video/avc" or "video/hevc". */
    private static String probeCodec(File file) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) return mime;
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                extractor.release();
            } catch (Throwable ignored) {
            }
        }
        return "unknown";
    }

    private static long parseLong(String value) {
        try {
            return value != null ? Long.parseLong(value) : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    /**
     * Called by the patched "video recorded" constructor with the recording and
     * its two reported dimensions. When a video was picked its file is returned
     * instead (one capture only), and the reported size is kept consistent with
     * the replacement.
     */
    public static synchronized File substituteVideo(File recording, int reportedA, int reportedB) {
        sVideoSizeApplied = false;
        if (!galleryUploadEnabled() || sVideoProcessing) return recording;
        if (sArmedSession != sCameraSession || sArmedPickId != sPickId || !cameraOpen) {
            log("ignoring cleared or stale video pick");
            return recording;
        }
        File replacement = sPendingVideoFile;
        if (replacement == null || !replacement.exists()) return recording;

        // The two reported ints are only dimensions when they match the
        // recording's own stored size (in either order); in other states they
        // mean something else and must be passed through untouched — overwriting
        // them corrupts what the pipeline configures from them.
        int[] recorded = storedSize(recording);
        if (recorded != null && recorded[0] > 0 && recorded[1] > 0) {
            if (reportedA == recorded[0] && reportedB == recorded[1]) {
                sVideoSizeA = sPendingVideoW;
                sVideoSizeB = sPendingVideoH;
                sVideoSizeApplied = true;
            } else if (reportedA == recorded[1] && reportedB == recorded[0]) {
                sVideoSizeA = sPendingVideoH;
                sVideoSizeB = sPendingVideoW;
                sVideoSizeApplied = true;
            }
        }
        log("video replaced; recording=" + (recorded != null ? recorded[0] + "x" + recorded[1] : "?")
                + " reported=" + reportedA + "x" + reportedB
                + (sVideoSizeApplied ? " -> " + sVideoSizeA + "x" + sVideoSizeB : " kept"));
        // The replacement file's ownership transfers to the app pipeline on
        // return; only the pending references are dropped here.
        sPickId++;
        sPendingVideoFile = null;
        sPendingVideoThumb = null;
        sPendingVideoSource = null;
        sArmedSession = -1;
        sArmedPickId = -1;
        MAIN.post(InstantsGalleryHelper::removePreviewOverlay);
        return replacement;
    }

    /** Stored (pre-rotation) dimensions of a video file, or null. */
    private static int[] storedSize(File video) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(video.getAbsolutePath());
            int w = (int) parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = (int) parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            return new int[]{w, h};
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** First reported dimension: the replacement's when replaced, else the original. */
    public static synchronized int videoSizeA(int original) {
        return sVideoSizeApplied ? sVideoSizeA : original;
    }

    /** Second reported dimension, see {@link #videoSizeA(int)}. */
    public static synchronized int videoSizeB(int original) {
        return sVideoSizeApplied ? sVideoSizeB : original;
    }


    private static Bitmap decodeImage(Context context, Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (java.io.InputStream in = context.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            int largest = Math.max(bounds.outWidth, bounds.outHeight);
            while (largest / sample > MAX_IMAGE_SIDE) sample *= 2;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap;
            try (java.io.InputStream in = context.getContentResolver().openInputStream(uri)) {
                bitmap = BitmapFactory.decodeStream(in, null, options);
            }
            return bitmap != null ? applyExifOrientation(context, uri, bitmap) : null;
        } catch (Throwable t) {
            log("decodeImage failed", t);
            return null;
        }
    }

    private static Bitmap applyExifOrientation(Context context, Uri uri, Bitmap bitmap) {
        try {
            android.media.ExifInterface exif;
            try (java.io.InputStream in = context.getContentResolver().openInputStream(uri)) {
                exif = new android.media.ExifInterface(in);
            }
            int orientation = exif.getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL);
            android.graphics.Matrix matrix = new android.graphics.Matrix();
            switch (orientation) {
                case android.media.ExifInterface.ORIENTATION_ROTATE_90: matrix.postRotate(90); break;
                case android.media.ExifInterface.ORIENTATION_ROTATE_180: matrix.postRotate(180); break;
                case android.media.ExifInterface.ORIENTATION_ROTATE_270: matrix.postRotate(270); break;
                case android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.postScale(-1, 1); break;
                case android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.postScale(1, -1); break;
                case android.media.ExifInterface.ORIENTATION_TRANSPOSE:
                    matrix.postRotate(90);
                    matrix.postScale(-1, 1);
                    break;
                case android.media.ExifInterface.ORIENTATION_TRANSVERSE:
                    matrix.postRotate(-90);
                    matrix.postScale(-1, 1);
                    break;
                default: return bitmap;
            }
            Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (rotated != bitmap) bitmap.recycle();
            return rotated;
        } catch (Throwable t) {
            return bitmap;
        }
    }

    /** Public log entry for the picker fragment. */
    public static void logPublic(String message) {
        log(message);
    }

    /**
     * Called by the patched capture lambda with the camera's bitmap. When an
     * image was picked, a mutable copy of it is returned instead and released
     * (one capture only). A copy is handed out because the app draws on and
     * recycles the bitmaps it owns.
     */
    public static synchronized Bitmap substituteCaptured(Bitmap original) {
        if (!galleryUploadEnabled() || sVideoProcessing) return original;
        if (sArmedSession != sCameraSession || sArmedPickId != sPickId || !cameraOpen) {
            log("ignoring cleared or stale photo pick");
            return original;
        }
        Bitmap source = sPendingBitmap;
        if (source == null || source.isRecycled()) return original;
        Bitmap result = cropToFraming(source);
        sPickId++;
        sPendingBitmap = null;
        sPendingVideoThumb = null;
        sPendingVideoFile = null;
        sPendingVideoSource = null;
        sArmedSession = -1;
        sArmedPickId = -1;
        MAIN.post(InstantsGalleryHelper::removePreviewOverlay);
        if (result == null) {
            // Never hand an uncropped gallery photo to the capture callback.
            log("framing crop failed; using the camera image");
            return original;
        }
        log("photo substituted " + result.getWidth() + "x" + result.getHeight()
                + " zoom=" + sFrameZoom);
        return result;
    }

    /**
     * The square the preview shows through the cutout, cropped from the full
     * resolution photo using the same zoom/pan the matrix uses on screen.
     */
    private static Bitmap cropToFraming(Bitmap source) {
        try {
            int bw = source.getWidth();
            int bh = source.getHeight();
            float k = Math.max(1f / bw, 1f / bh) * sFrameZoom;
            float ox = (0.5f + sFramePanX) - k * bw / 2f;
            float oy = (0.5f + sFramePanY) - k * bh / 2f;
            ox = Math.max(1f - k * bw, Math.min(0f, ox));
            oy = Math.max(1f - k * bh, Math.min(0f, oy));
            int x0 = Math.max(0, Math.round(-ox / k));
            int y0 = Math.max(0, Math.round(-oy / k));
            int x1 = Math.min(bw, Math.round((1f - ox) / k));
            int y1 = Math.min(bh, Math.round((1f - oy) / k));
            int side = Math.min(x1 - x0, y1 - y0);
            if (side <= 0) return null;
            int cx = x0 + (x1 - x0 - side) / 2;
            int cy = y0 + (y1 - y0 - side) / 2;
            Bitmap cropped = Bitmap.createBitmap(source, cx, cy, side, side);
            if (cropped == source) {
                cropped = source.copy(Bitmap.Config.ARGB_8888, true);
            } else {
                Bitmap mutable = cropped.copy(Bitmap.Config.ARGB_8888, true);
                cropped.recycle();
                cropped = mutable;
            }
            return cropped;
        } catch (Throwable t) {
            log("crop failed", t);
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Header button resources (resolved by name; ids shift between builds)
    // ------------------------------------------------------------------

    /** Animation resource id, resolved by name. */
    public static int animId(String name) {
        return resolveId(name, "anim");
    }

    private static int resolveId(String name, String type) {
        try {
            Context context = appContext();
            if (context == null) return 0;
            int id = context.getResources().getIdentifier(name, type, context.getPackageName());
            if (id == 0) log("resource not found: " + type + "/" + name);
            return id;
        } catch (Throwable t) {
            log("resolveId failed for " + name, t);
            return 0;
        }
    }

    private static Context appContext() {
        Activity activity = activityRef.get();
        return activity != null ? activity.getApplicationContext() : null;
    }

    private static void log(String message) {
        Log.i(TAG, message);
    }

    private static void log(String message, Throwable t) {
        Log.w(TAG, message, t);
    }
}
