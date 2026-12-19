/*
 * Runtime-gated screenshot & screen-recording detection hooks for Snapchat.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Activity;
import android.content.ContentResolver;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.view.WindowManager;

import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Safe runtime-toggleable wrappers so disabling the bypass restores stock behavior cleanly. */
public final class SnapchatPrivacyHooks {
    private static final String TAG = "MelonekoSnapPrivacy";

    private SnapchatPrivacyHooks() {}

    public static boolean isScreenshotBypassEnabled() {
        return SnapchatSettings.isScreenshotBypassEnabled();
    }

    public static void unregisterScreenCapture(Activity activity, Activity.ScreenCaptureCallback cb) {
        if (activity == null || cb == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return;
        }
        try {
            activity.unregisterScreenCaptureCallback(cb);
        } catch (Throwable t) {
            Log.d(TAG, "Ignored unregisterScreenCaptureCallback: " + t.getMessage());
        }
    }

    public static void removeScreenRecording(WindowManager wm, Consumer<Integer> cb) {
        if (wm == null || cb == null || Build.VERSION.SDK_INT < 35) {
            return;
        }
        try {
            wm.removeScreenRecordingCallback(cb);
        } catch (Throwable t) {
            Log.d(TAG, "Ignored removeScreenRecordingCallback: " + t.getMessage());
        }
    }

    public static void registerObserverIfAllowed(
            ContentResolver resolver,
            Uri uri,
            boolean notifyForDescendants,
            ContentObserver observer
    ) {
        if (isScreenshotBypassEnabled() || resolver == null || uri == null || observer == null) {
            return;
        }
        resolver.registerContentObserver(uri, notifyForDescendants, observer);
    }

    public static void registerScreenCaptureIfAllowed(
            Activity activity,
            Executor executor,
            Activity.ScreenCaptureCallback cb
    ) {
        if (isScreenshotBypassEnabled() || activity == null || executor == null || cb == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.registerScreenCaptureCallback(executor, cb);
        }
    }

    public static int addScreenRecordingIfAllowed(
            WindowManager wm,
            Executor executor,
            Consumer<Integer> cb
    ) {
        if (isScreenshotBypassEnabled() || wm == null || executor == null || cb == null) {
            return 0;
        }
        if (Build.VERSION.SDK_INT >= 35) {
            return wm.addScreenRecordingCallback(executor, cb);
        }
        return 0;
    }
}
