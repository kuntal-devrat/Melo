/*
 * Lightweight Material You dynamic palette helper for Snapchat (zero external dependencies).
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;

/** Resolves system wallpaper or custom-seed Material You colors for dark/AMOLED/light surfaces. */
public final class SnapchatMaterialYou {
    // 0 means follow Android 12+ system wallpaper palette.
    public static final int[] SEED_PRESETS = {
            0x00000000, // System wallpaper
            0xFF3F8CFE, // Ocean Blue
            0xFF8B5CF6, // Lavender
            0xFFEC4899, // Rose
            0xFF10B981, // Emerald
            0xFFF59E0B, // Amber
            0xFFEF4444, // Coral Red
    };

    public static final String[] SEED_LABELS = {
            "System", "Blue", "Purple", "Rose", "Green", "Amber", "Coral"
    };

    private SnapchatMaterialYou() {}

    public static int accentColor(Context context) {
        int seed = SnapchatSettings.getSeedColor(context);
        if (seed != 0) {
            return shiftTone(seed, 0.72f, 0.85f);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return context.getColor(android.R.color.system_accent1_300);
            } catch (Throwable ignored) {
            }
        }
        return 0xFF8AB4F8;
    }

    public static int darkSurfaceBase(Context context, boolean amoled) {
        if (amoled) return 0xFF000000;
        int seed = SnapchatSettings.getSeedColor(context);
        if (seed != 0) {
            return shiftTone(seed, 0.08f, 0.20f);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return context.getColor(android.R.color.system_neutral1_900);
            } catch (Throwable ignored) {
            }
        }
        return 0xFF101216;
    }

    public static int darkCardSurface(Context context, boolean amoled) {
        int seed = SnapchatSettings.getSeedColor(context);
        if (seed != 0) {
            return shiftTone(seed, amoled ? 0.08f : 0.14f, 0.24f);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                int base = context.getColor(android.R.color.system_neutral1_800);
                return amoled ? blend(base, 0xFF000000, 0.55f) : base;
            } catch (Throwable ignored) {
            }
        }
        return amoled ? 0xFF0E0F12 : 0xFF1B1E24;
    }

    public static int darkDividerColor(Context context, boolean amoled) {
        int card = darkCardSurface(context, amoled);
        return blend(card, accentColor(context), 0.16f);
    }

    public static int lightSurfaceBase(Context context) {
        int seed = SnapchatSettings.getSeedColor(context);
        if (seed != 0) {
            return shiftTone(seed, 0.96f, 0.12f);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return context.getColor(android.R.color.system_neutral1_50);
            } catch (Throwable ignored) {
            }
        }
        return 0xFFF4F6FA;
    }

    public static int lightCardSurface(Context context) {
        int seed = SnapchatSettings.getSeedColor(context);
        if (seed != 0) {
            return shiftTone(seed, 0.99f, 0.06f);
        }
        return 0xFFFFFFFF;
    }

    private static int shiftTone(int color, float value, float satScale) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.min(1f, hsv[1] * satScale);
        hsv[2] = Math.max(0f, Math.min(1f, value));
        return Color.HSVToColor(hsv);
    }

    private static int blend(int c1, int c2, float ratio) {
        float inv = 1f - ratio;
        int r = Math.round(Color.red(c1) * inv + Color.red(c2) * ratio);
        int g = Math.round(Color.green(c1) * inv + Color.green(c2) * ratio);
        int b = Math.round(Color.blue(c1) * inv + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
    }
}
