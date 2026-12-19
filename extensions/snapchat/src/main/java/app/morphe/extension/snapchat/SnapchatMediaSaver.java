/*
 * Meloneko Snapchat 1-click local media saver (Spotlight, Stories, and Snaps).
 * Saves directly via MediaStore into Movies/Meloneko-Snapchat or Pictures/Meloneko-Snapchat.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Floating 1-click download button for Spotlight videos, Stories, and Snaps. */
public final class SnapchatMediaSaver {
    private static final String TAG = "MelonekoSnapSave";
    private static final String FOLDER = "Meloneko-Snapchat";
    private static final String BTN_TAG = "meloneko_snap_dl_btn";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static volatile WeakReference<TextureView> activeVideoRef = new WeakReference<>(null);
    private static volatile WeakReference<ImageView> activeImageRef = new WeakReference<>(null);
    private static volatile Uri activeVideoUri;
    private static volatile long lastVideoTimeMs;
    private static volatile long lastImageTimeMs;

    private SnapchatMediaSaver() {}

    /** Hooked at the start of TextureVideoViewPlayer->i(List, boolean). */
    public static void onVideoSources(Object playerView, List<?> sources) {
        if (playerView instanceof TextureView) {
            activeVideoRef = new WeakReference<>((TextureView) playerView);
        }
        if (sources != null && !sources.isEmpty()) {
            Object first = sources.get(0);
            Uri uri = extractUri(first);
            if (uri != null) {
                activeVideoUri = uri;
                lastVideoTimeMs = System.currentTimeMillis();
            }
        }
    }

    /** Called by SnapchatUiHooks when a visible FitWidthImageView is encountered. */
    public static void onImageViewVisible(ImageView imageView) {
        if (imageView == null || imageView.getDrawable() == null) return;
        if (imageView.getWidth() < 200 || imageView.getHeight() < 200) return;
        activeImageRef = new WeakReference<>(imageView);
        lastImageTimeMs = System.currentTimeMillis();
    }

    /** Adds or hides the floating 1-click download button on the current Activity overlay. */
    public static void updateOverlay(Activity activity, View decor, boolean mediaVisible) {
        if (activity == null || !(decor instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) decor;
        View existing = root.findViewWithTag(BTN_TAG);

        boolean enabled = SnapchatSettings.isDownloadButtonEnabled(activity);
        if (!enabled || !mediaVisible) {
            if (existing != null) existing.setVisibility(View.GONE);
            return;
        }

        if (existing != null) {
            existing.setVisibility(View.VISIBLE);
            existing.bringToFront();
            return;
        }

        float d = activity.getResources().getDisplayMetrics().density;
        int size = Math.round(44f * d);
        FrameLayout button = new FrameLayout(activity);
        button.setTag(BTN_TAG);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x9912141A);
        bg.setStroke(Math.max(1, Math.round(d * 0.9f)), 0x55FFFFFF);
        button.setBackground(bg);
        button.setElevation(Math.round(6f * d));

        View icon = new DownloadArrowView(activity);
        int iconSize = Math.round(22f * d);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(iconSize, iconSize);
        iconLp.gravity = Gravity.CENTER;
        button.addView(icon, iconLp);

        button.setOnClickListener(v -> saveActiveMedia(activity));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.END | Gravity.BOTTOM;
        lp.rightMargin = Math.round(14f * d);
        lp.bottomMargin = Math.round(132f * d);
        root.addView(button, lp);
        button.bringToFront();
    }

    private static void saveActiveMedia(Activity activity) {
        final Context appCtx = activity.getApplicationContext();
        final TextureView videoView = activeVideoRef.get();
        final Uri uri = activeVideoUri;
        final ImageView imageView = activeImageRef.get();

        boolean videoShown = isEffectivelyVisible(videoView) && uri != null;
        boolean imageShown = isEffectivelyVisible(imageView) && imageView.getDrawable() != null;

        if (videoShown && (!imageShown || lastVideoTimeMs >= lastImageTimeMs)) {
            toast(appCtx, "Saving video...");
            IO.execute(() -> saveVideo(appCtx, uri));
            return;
        }
        if (imageShown) {
            Bitmap bmp = renderDrawableToBitmap(imageView.getDrawable());
            if (bmp == null) {
                toast(appCtx, "Could not read displayed image");
                return;
            }
            toast(appCtx, "Saving photo...");
            IO.execute(() -> saveBitmap(appCtx, bmp));
            return;
        }
        if (uri != null) {
            toast(appCtx, "Saving video...");
            IO.execute(() -> saveVideo(appCtx, uri));
            return;
        }
        toast(appCtx, "No Spotlight, Story, or Snap media detected on screen");
    }

    private static void saveVideo(Context context, Uri uri) {
        InputStream in = null;
        OutputStream out = null;
        Uri targetUri = null;
        HttpURLConnection conn = null;
        ContentResolver resolver = context.getContentResolver();
        try {
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if ("http".equals(scheme) || "https".equals(scheme)) {
                conn = (HttpURLConnection) new URL(uri.toString()).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.connect();
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IllegalStateException("HTTP " + code);
                }
                in = conn.getInputStream();
            } else {
                in = resolver.openInputStream(uri);
            }
            if (in == null) {
                throw new IllegalStateException("Stream unavailable for " + scheme + " URI");
            }

            String name = "Snap_" + timestamp() + ".mp4";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER);
                values.put(MediaStore.Video.Media.IS_PENDING, 1);
            }
            targetUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (targetUri == null) {
                throw new IllegalStateException("MediaStore insert failed");
            }
            out = resolver.openOutputStream(targetUri);
            if (out == null) {
                throw new IllegalStateException("Could not open MediaStore output stream");
            }
            byte[] buf = new byte[16 * 1024];
            long total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
                total += read;
            }
            out.flush();
            if (total == 0) {
                throw new IllegalStateException("Empty video stream");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Video.Media.IS_PENDING, 0);
                resolver.update(targetUri, done, null, null);
            }
            toast(context, "Saved video to Movies/" + FOLDER);
        } catch (Throwable t) {
            Log.e(TAG, "Failed saving video from " + uri, t);
            if (targetUri != null) {
                try {
                    resolver.delete(targetUri, null, null);
                } catch (Throwable ignored) {
                }
            }
            toast(context, "Save failed: " + t.getMessage());
        } finally {
            closeQuietly(in);
            closeQuietly(out);
            if (conn != null) conn.disconnect();
        }
    }

    private static void saveBitmap(Context context, Bitmap bitmap) {
        OutputStream out = null;
        Uri targetUri = null;
        ContentResolver resolver = context.getContentResolver();
        try {
            String name = "Snap_" + timestamp() + ".jpg";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER);
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
            }
            targetUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (targetUri == null) {
                throw new IllegalStateException("MediaStore insert failed");
            }
            out = resolver.openOutputStream(targetUri);
            if (out == null) {
                throw new IllegalStateException("Could not open MediaStore output stream");
            }
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                throw new IllegalStateException("JPEG encode failed");
            }
            out.flush();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(targetUri, done, null, null);
            }
            toast(context, "Saved photo to Pictures/" + FOLDER);
        } catch (Throwable t) {
            Log.e(TAG, "Failed saving photo", t);
            if (targetUri != null) {
                try {
                    resolver.delete(targetUri, null, null);
                } catch (Throwable ignored) {
                }
            }
            toast(context, "Save failed: " + t.getMessage());
        } finally {
            closeQuietly(out);
        }
    }

    private static Uri extractUri(Object item) {
        if (item == null) return null;
        if (item instanceof Uri) return (Uri) item;
        try {
            Field f = item.getClass().getDeclaredField("a");
            f.setAccessible(true);
            Object v = f.get(item);
            if (v instanceof Uri) return (Uri) v;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Bitmap renderDrawableToBitmap(Drawable drawable) {
        if (drawable == null) return null;
        if (drawable instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) drawable).getBitmap();
            if (b != null && !b.isRecycled()) return b;
        }
        int w = drawable.getIntrinsicWidth();
        int h = drawable.getIntrinsicHeight();
        if (w <= 0 || h <= 0) return null;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        drawable.setBounds(0, 0, w, h);
        drawable.draw(canvas);
        return out;
    }

    private static boolean isEffectivelyVisible(View v) {
        return v != null && v.isAttachedToWindow() && v.getVisibility() == View.VISIBLE
                && v.getWidth() > 0 && v.getHeight() > 0;
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
    }

    private static void toast(Context context, String msg) {
        MAIN.post(() -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show());
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Throwable ignored) {
        }
    }

    /** Crisp white downward download arrow drawn without XML resources. */
    private static final class DownloadArrowView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        DownloadArrowView(Context context) {
            super(context);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            paint.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.11f));
            path.reset();
            path.moveTo(w * 0.50f, h * 0.16f);
            path.lineTo(w * 0.50f, h * 0.66f);
            path.moveTo(w * 0.27f, h * 0.44f);
            path.lineTo(w * 0.50f, h * 0.67f);
            path.lineTo(w * 0.73f, h * 0.44f);
            path.moveTo(w * 0.22f, h * 0.82f);
            path.lineTo(w * 0.78f, h * 0.82f);
            canvas.drawPath(path, paint);
        }
    }
}
