/*
 * Meloneko Snapchat runtime settings & launcher shortcut.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** SharedPreferences-backed toggles for Snapchat patches. */
public final class SnapchatSettings {
    private static final String TAG = "MelonekoSnap";
    public static final String PREFS = "app.morphe.extension.snapchat";

    public static final String META_SETTINGS = "app.morphe.extension.snapchat.settings";
    public static final String META_AMOLED = "app.morphe.extension.snapchat.amoled";
    public static final String META_OPEN_CHATS = "app.morphe.extension.snapchat.open_chats";
    public static final String META_SCREENSHOT_BYPASS = "app.morphe.extension.snapchat.screenshot_bypass";
    public static final String META_DOWNLOADS = "app.morphe.extension.snapchat.media_downloads";

    public static final String KEY_AMOLED = "amoled_theme";
    public static final String KEY_MATERIAL_YOU = "material_you_theme";
    public static final String KEY_SEED_COLOR = "material_you_seed";
    public static final String KEY_OPEN_CHATS = "open_chats_on_launch";
    public static final String KEY_HIDE_MAP = "hide_map_tab";
    public static final String KEY_HIDE_STORIES = "hide_stories_tab";
    public static final String KEY_HIDE_SPOTLIGHT = "hide_spotlight_tab";
    public static final String KEY_HIDE_MY_AI = "hide_my_ai";
    public static final String KEY_HIDE_TEAM = "hide_team_snapchat";
    public static final String KEY_SCREENSHOT_BYPASS = "screenshot_detection_bypass";
    public static final String KEY_DOWNLOAD_BUTTON = "media_download_button";

    private static volatile SharedPreferences prefs;
    private static volatile boolean metaLoaded;
    private static volatile boolean hasSettingsPatch;
    private static volatile boolean hasAmoledPatch;
    private static volatile boolean hasOpenChatsPatch;
    private static volatile boolean hasScreenshotBypassPatch;
    private static volatile boolean hasDownloadsPatch;
    private static volatile boolean screenshotBypassCached;

    private SnapchatSettings() {}

    public static void init(Application app) {
        if (app == null) return;
        try {
            prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            loadMeta(app);
            screenshotBypassCached = hasScreenshotBypassPatch
                    && prefs.getBoolean(KEY_SCREENSHOT_BYPASS, false);
            if (hasSettingsPatch) {
                registerShortcut(app);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Failed to init settings", t);
        }
    }

    private static void loadMeta(Context context) {
        if (metaLoaded) return;
        metaLoaded = true;
        try {
            ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA);
            if (info.metaData != null) {
                hasSettingsPatch = info.metaData.getBoolean(META_SETTINGS, false);
                hasAmoledPatch = info.metaData.getBoolean(META_AMOLED, false);
                hasOpenChatsPatch = info.metaData.getBoolean(META_OPEN_CHATS, false);
                hasScreenshotBypassPatch = info.metaData.getBoolean(META_SCREENSHOT_BYPASS, false);
                hasDownloadsPatch = info.metaData.getBoolean(META_DOWNLOADS, false);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void registerShortcut(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return;
        try {
            ShortcutManager sm = context.getSystemService(ShortcutManager.class);
            if (sm == null) return;
            Intent intent = new Intent(context, SnapchatSettingsActivity.class);
            intent.setAction(Intent.ACTION_VIEW);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ShortcutInfo shortcut = new ShortcutInfo.Builder(context, "meloneko_snap_settings")
                    .setShortLabel("Meloneko")
                    .setLongLabel("Meloneko settings")
                    .setIcon(Icon.createWithResource(context, android.R.drawable.ic_menu_preferences))
                    .setIntent(intent)
                    .build();
            List<ShortcutInfo> current = new ArrayList<>(sm.getDynamicShortcuts());
            current.removeIf(s -> "meloneko_snap_settings".equals(s.getId()));
            current.add(0, shortcut);
            int max = Math.max(1, sm.getMaxShortcutCountPerActivity());
            if (current.size() > max) {
                current = current.subList(0, max);
            }
            sm.setDynamicShortcuts(current);
        } catch (Throwable t) {
            Log.w(TAG, "Could not register settings shortcut", t);
        }
    }

    public static SharedPreferences prefs(Context context) {
        SharedPreferences p = prefs;
        if (p == null && context != null) {
            p = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            prefs = p;
        }
        return p;
    }

    public static boolean getBoolean(String key, boolean defaultValue) {
        SharedPreferences p = prefs;
        if (p == null) return defaultValue;
        return p.getBoolean(key, defaultValue);
    }

    public static void setScreenshotBypassEnabled(Context context, boolean enabled) {
        SharedPreferences p = prefs(context);
        if (p != null) {
            p.edit().putBoolean(KEY_SCREENSHOT_BYPASS, enabled).apply();
        }
        screenshotBypassCached = hasScreenshotBypassPatch && enabled;
    }

    public static boolean isScreenshotBypassEnabled() {
        return hasScreenshotBypassPatch && screenshotBypassCached;
    }

    public static boolean isAmoledEnabled(Context context) {
        loadMeta(context);
        if (!hasAmoledPatch) return false;
        SharedPreferences p = prefs(context);
        return p == null || p.getBoolean(KEY_AMOLED, true);
    }

    public static boolean isMaterialYouEnabled(Context context) {
        loadMeta(context);
        if (!hasAmoledPatch) return false;
        SharedPreferences p = prefs(context);
        return p != null && p.getBoolean(KEY_MATERIAL_YOU, false);
    }

    public static int getSeedColor(Context context) {
        SharedPreferences p = prefs(context);
        return p != null ? p.getInt(KEY_SEED_COLOR, 0) : 0;
    }

    public static boolean isOpenChatsEnabled(Context context) {
        loadMeta(context);
        if (!hasOpenChatsPatch) return false;
        SharedPreferences p = prefs(context);
        return p == null || p.getBoolean(KEY_OPEN_CHATS, true);
    }

    public static boolean isTabHidden(int bitMask, boolean patchedDefault) {
        if (!patchedDefault) return false;
        switch (bitMask) {
            case UiTabs.MAP: return getBoolean(KEY_HIDE_MAP, true);
            case UiTabs.STORIES: return getBoolean(KEY_HIDE_STORIES, true);
            case UiTabs.SPOTLIGHT: return getBoolean(KEY_HIDE_SPOTLIGHT, true);
            default: return false;
        }
    }

    public static boolean isHideMyAiEnabled(boolean patchedDefault) {
        return patchedDefault && getBoolean(KEY_HIDE_MY_AI, true);
    }

    public static boolean isHideTeamEnabled(boolean patchedDefault) {
        return patchedDefault && getBoolean(KEY_HIDE_TEAM, true);
    }

    public static boolean hasThemePatch() {
        return hasAmoledPatch;
    }

    public static boolean hasOpenChatsPatch() {
        return hasOpenChatsPatch;
    }

    public static boolean hasScreenshotBypassPatch() {
        return hasScreenshotBypassPatch;
    }

    public static boolean hasDownloadsPatch() {
        return hasDownloadsPatch;
    }

    public static boolean isDownloadButtonEnabled(Context context) {
        loadMeta(context);
        if (!hasDownloadsPatch) return false;
        SharedPreferences p = prefs(context);
        return p == null || p.getBoolean(KEY_DOWNLOAD_BUTTON, true);
    }
}
