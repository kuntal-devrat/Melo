/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

/**
 * One-time warning shown on the first visible screen of the patched app (login or main).
 * Enabled only when the Show disclaimer patch adds its manifest meta-data flag.
 */
public final class Disclaimer implements Application.ActivityLifecycleCallbacks {
    private static final String PREFS = "app.morphe.extension.snapchat";
    private static final String KEY_ACK = "disclaimer_ack";
    private static final String META_ENABLED = "app.morphe.extension.snapchat.disclaimer";
    private static final String TAG = "SnapDisclaimer";

    private AlertDialog dialog;
    private Activity host;
    private boolean done;

    private Disclaimer() {}

    public static void register(Application app) {
        app.registerActivityLifecycleCallbacks(new Disclaimer());
    }

    private static boolean enabled(Activity activity) throws Exception {
        ApplicationInfo info = activity.getPackageManager()
                .getApplicationInfo(activity.getPackageName(), PackageManager.GET_META_DATA);
        return info.metaData != null && info.metaData.getBoolean(META_ENABLED, false);
    }

    @Override
    public void onActivityResumed(final Activity activity) {
        if (done || dialog != null) return;
        try {
            if (!enabled(activity)) {
                done = true;
                return;
            }
            final SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (prefs.getBoolean(KEY_ACK, false)) {
                done = true;
                return;
            }
            dialog = new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Modified app")
                    .setMessage("This Snapchat build is modified with experimental patches. "
                            + "Snapchat actively restricts modified apps, so your account may be "
                            + "locked or banned.\n\n"
                            + "Use a test account you do not care about.")
                    .setCancelable(false)
                    .setPositiveButton("I understand", (d, which) -> {
                        prefs.edit().putBoolean(KEY_ACK, true).apply();
                        done = true;
                    })
                    .create();
            dialog.setOnDismissListener(d -> dialog = null);
            host = activity;
            dialog.show();
        } catch (Throwable error) {
            Log.e(TAG, "failed", error);
            done = true;
        }
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        if (dialog != null && host == activity) {
            dialog.dismiss();
            dialog = null;
        }
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
