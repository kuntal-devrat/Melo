/*
 * Meloneko Snapchat runtime UI hooks (AMOLED black theme, Chats on launch, hide GenAI camera CTA).
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Activity;
import android.app.Application;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;

import java.util.WeakHashMap;

/** Activity lifecycle hooks for AMOLED black surfaces, Chats startup tab, and My AI CTA hiding. */
public final class SnapchatUiHooks implements Application.ActivityLifecycleCallbacks {
    private static final int ID_CHAT_TAB = 0x7f0b11b8; // ngs_chat_icon_container (14.36.1.0)
    private static final String MAIN_ACTIVITY = "com.snap.mushroom.MainActivity";
    private static final String GENAI_CTA_VIEW = "com.snap.lenses.camera.cta.DefaultGenAiCtaView";

    private static boolean openChatsHandled;
    private static final WeakHashMap<View, ViewTreeObserver.OnGlobalLayoutListener> listeners =
            new WeakHashMap<>();

    private SnapchatUiHooks() {}

    public static void register(Application app) {
        app.registerActivityLifecycleCallbacks(new SnapchatUiHooks());
    }

    @Override
    public void onActivityResumed(Activity activity) {
        if (activity instanceof SnapchatSettingsActivity) return;

        final boolean amoled = SnapchatSettings.isAmoledEnabled(activity) && isDarkTheme(activity);
        final boolean hideAi = UiChatList.shouldHideMyAi();

        if (amoled) {
            applyWindowAmoled(activity.getWindow());
        }

        if (amoled || hideAi) {
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            if (decor != null) {
                walkViewTree(decor, amoled, hideAi, 0);
                attachObserver(decor, activity);
            }
        }

        if (!openChatsHandled && MAIN_ACTIVITY.equals(activity.getClass().getName())
                && SnapchatSettings.isOpenChatsEnabled(activity)) {
            openChatsHandled = true;
            tryOpenChatsTab(activity.getWindow() != null ? activity.getWindow().getDecorView() : null, 0);
        }
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        Window w = activity.getWindow();
        if (w == null) return;
        View decor = w.getDecorView();
        ViewTreeObserver.OnGlobalLayoutListener listener = listeners.remove(decor);
        if (listener != null) {
            try {
                decor.getViewTreeObserver().removeOnGlobalLayoutListener(listener);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void attachObserver(View decor, Activity activity) {
        if (listeners.containsKey(decor)) return;
        final long[] lastRun = {0L};
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastRun[0] < 120L) return;
            lastRun[0] = now;
            boolean amoled = SnapchatSettings.isAmoledEnabled(activity) && isDarkTheme(activity);
            boolean hideAi = UiChatList.shouldHideMyAi();
            if (amoled || hideAi) {
                walkViewTree(decor, amoled, hideAi, 0);
            }
        };
        decor.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        listeners.put(decor, listener);
    }

    private static void tryOpenChatsTab(View decor, int attempt) {
        if (decor == null || attempt > 12) return;
        decor.postDelayed(() -> {
            View tab = decor.findViewById(ID_CHAT_TAB);
            if (tab != null && tab.getVisibility() == View.VISIBLE && tab.isAttachedToWindow()) {
                tab.performClick();
            } else {
                tryOpenChatsTab(decor, attempt + 1);
            }
        }, 180L);
    }

    private static boolean isDarkTheme(Activity activity) {
        int mode = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (mode == Configuration.UI_MODE_NIGHT_YES) return true;
        Window w = activity.getWindow();
        if (w != null && w.getDecorView().getBackground() instanceof ColorDrawable) {
            int c = ((ColorDrawable) w.getDecorView().getBackground()).getColor();
            if (Color.alpha(c) > 200) {
                int lum = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3;
                return lum < 0x30;
            }
        }
        return false;
    }

    private static void applyWindowAmoled(Window window) {
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.setNavigationBarDividerColor(Color.BLACK);
        }
    }

    private static void walkViewTree(View v, boolean amoled, boolean hideAi, int depth) {
        if (v == null || depth > 14) return;
        if (hideAi && GENAI_CTA_VIEW.equals(v.getClass().getName())) {
            if (v.getVisibility() != View.GONE) {
                v.setVisibility(View.GONE);
            }
            return;
        }
        if (amoled) {
            recolorIfDarkNeutral(v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0, n = g.getChildCount(); i < n; i++) {
                walkViewTree(g.getChildAt(i), amoled, hideAi, depth + 1);
            }
        }
    }

    private static void recolorIfDarkNeutral(View v) {
        Drawable bg = v.getBackground();
        if (bg instanceof ColorDrawable) {
            ColorDrawable cd = (ColorDrawable) bg;
            int target = amoledReplacement(cd.getColor());
            if (target != 0 && target != cd.getColor()) {
                v.setBackgroundColor(target);
            }
        } else if (bg instanceof GradientDrawable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            GradientDrawable gd = (GradientDrawable) bg;
            if (gd.getColor() != null) {
                int color = gd.getColor().getDefaultColor();
                int target = amoledReplacement(color);
                if (target != 0 && target != color) {
                    gd.mutate();
                    gd.setColor(target);
                }
            }
        }
    }

    /** Maps opaque neutral dark-gray colors (#050505..#242424) to #000000 or #080808. */
    private static int amoledReplacement(int color) {
        if (Color.alpha(color) < 235) return 0;
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max - min > 14) return 0;
        int lum = (r + g + b) / 3;
        if (lum < 0x05 || lum > 0x24) return 0;
        return lum <= 0x16 ? 0xFF000000 : 0xFF080808;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
