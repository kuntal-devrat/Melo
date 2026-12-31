/*
 * Copyright (C) 2026 Meloneko contributors
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.settings;

import static app.morphe.extension.instagram.utils.IgStr.str;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.preference.fragments.FragmentHook;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * Adds a native-styled Meloneko Settings row at the top of Instagram's Settings and activity
 * screen ({@code screen_id = MAIN_SETTINGS_SCREEN}).
 * <p>
 * Instagram renders that screen in Jetpack Compose from a server-sent list, so the row wraps
 * the returned {@code ComposeView} inside a vertical {@link LinearLayout} with the matching
 * light/dark background color instead of mutating the server-driven list.
 * <p>
 * Hooked from the settings fragment's {@code onCreateView}: {@link #creating} at entry and
 * {@link #withRow} on every returned {@link View}.
 */
public final class SettingsScreenRow {
    static final String SCREEN_ID = "screen_id";
    static final String MAIN_SETTINGS_SCREEN = "MAIN_SETTINGS_SCREEN";
    static final String TAG = "meloneko_settings_row";
    static final String HUSHGRAM_TAG = "hushgram_settings_row";
    static final String SOUTHSTAR21_TAG = "southstar21_settings_row";

    private static WeakReference<Object> creating = new WeakReference<>(null);
    private static volatile boolean hooked;

    private SettingsScreenRow() {
    }

    /** Called during app startup when SettingsScreenCreateViewFingerprint patched successfully. */
    @SuppressWarnings("unused")
    public static void markHooked() {
        hooked = true;
    }

    public static boolean isHooked() {
        return hooked;
    }

    /** True only when the Settings screen row hook is active and the row toggle is ON. */
    public static boolean isRowActive() {
        return hooked && isEnabled();
    }

    /** True when the hook is active and the user chose to hide the profile settings button/icon. */
    public static boolean isHiddenOnProfile() {
        return hooked && SharedPref.getBooleanPref(Settings.HIDE_SETTINGS_FROM_PROFILE);
    }

    @SuppressWarnings("unused")
    public static void creating(@Nullable Object fragment) {
        creating = new WeakReference<>(fragment);
    }

    /** Wraps {@code screen} with the Meloneko Settings row when enabled on MAIN_SETTINGS_SCREEN. */
    @SuppressWarnings("unused")
    @Nullable
    public static View withRow(@Nullable View screen) {
        Object fragment = creating.get();
        creating = new WeakReference<>(null);
        try {
            if (screen == null || !isEnabled() || !isMainScreen(fragment)) {
                return screen;
            }
            return addRow(screen);
        } catch (Throwable t) {
            Logger.printException(() -> "SettingsScreenRow failed", t);
            return screen;
        }
    }

    static boolean isEnabled() {
        return SharedPref.getBooleanPref(Settings.SHOW_SETTINGS_SCREEN_ROW);
    }

    @SuppressWarnings("deprecation") // Typed getSerializable requires API 33.
    static boolean isMainScreen(@Nullable Bundle arguments) {
        if (arguments == null) return false;
        Object screen = arguments.getSerializable(SCREEN_ID);
        return screen instanceof Enum && MAIN_SETTINGS_SCREEN.equals(((Enum<?>) screen).name());
    }

    private static boolean isMainScreen(@Nullable Object fragment) throws ReflectiveOperationException {
        if (fragment == null) return false;
        Object arguments = fragment.getClass().getMethod("getArguments").invoke(fragment);
        return arguments instanceof Bundle && isMainScreen((Bundle) arguments);
    }

    @NonNull
    static View addRow(@NonNull View screen) {
        Context context = screen.getContext();
        int background = resolveBackground(context);
        boolean dark = isDark(background);
        int titleColor = dark ? 0xFFF5F5F5 : 0xFF0C1014;
        int secondaryColor = dark ? 0xFF9EA5AD : 0xFF6B7280;
        int dividerColor = dark ? 0xFF262A30 : 0xFFE5E7EB;

        // Coexist cleanly if HushGram or southstar21 already wrapped this ComposeView in a column.
        if (screen instanceof LinearLayout) {
            LinearLayout column = (LinearLayout) screen;
            if (column.findViewWithTag(TAG) != null) return screen;
            for (int i = 0; i < column.getChildCount(); i++) {
                Object childTag = column.getChildAt(i).getTag();
                if (HUSHGRAM_TAG.equals(childTag) || SOUTHSTAR21_TAG.equals(childTag)) {
                    int insertAt = Math.min(i + 2, column.getChildCount());
                    View row = buildRow(context, titleColor, secondaryColor);
                    View divider = buildDivider(context, dividerColor);
                    column.addView(row, insertAt, matchWrap());
                    column.addView(divider, insertAt + 1, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.75f))));
                    return screen;
                }
            }
        }

        if (screen.getParent() != null) return screen;

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(background);
        column.addView(buildRow(context, titleColor, secondaryColor), matchWrap());
        column.addView(buildDivider(context, dividerColor), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.75f))));
        column.addView(screen, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return column;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static View buildDivider(@NonNull Context context, int color) {
        View divider = new View(context);
        divider.setBackgroundColor(color);
        return divider;
    }

    private static View buildRow(@NonNull Context context, int titleColor, int secondaryColor) {
        LinearLayout row = new LinearLayout(context);
        row.setTag(TAG);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(context, 56f));
        int padH = dp(context, 16f);
        int padV = dp(context, 8f);
        row.setPaddingRelative(padH, padV, padH, padV);
        int rippleColor = (secondaryColor & 0x00FFFFFF) | 0x33000000;
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(rippleColor), null, new ColorDrawable(Color.WHITE)));
        row.setClickable(true);
        row.setFocusable(true);

        ImageView icon = new ImageView(context);
        int iconSize = dp(context, 28f);
        Drawable drawable = loadLogo(context);
        if (drawable != null) {
            icon.setImageDrawable(drawable);
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            final float cornerRadius = dp(context, 7f);
            icon.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
                }
            });
            icon.setClipToOutline(true);
        } else {
            icon.setImageDrawable(new GearDrawable(titleColor, dp(context, 2f)));
            int iconPad = dp(context, 3f);
            icon.setPadding(iconPad, iconPad, iconPad, iconPad);
        }
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.setMarginEnd(dp(context, 16f));
        row.addView(icon, iconLp);

        TextView title = new TextView(context);
        title.setText(resolveTitle());
        title.setTextColor(titleColor);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView chevron = new ImageView(context);
        chevron.setImageDrawable(new ChevronDrawable(secondaryColor, dp(context, 1.8f)));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(context, 16f), dp(context, 24f)));

        row.setOnClickListener(v -> {
            Activity activity = activityOf(v.getContext());
            if (activity != null) {
                Utils.setActivity(activity);
            }
            FragmentHook.startSettings();
        });
        return row;
    }

    @NonNull
    private static String resolveTitle() {
        try {
            String value = str("piko_settings_row_title");
            if (value != null && !value.isEmpty() && !value.equals("piko_settings_row_title")) {
                return value;
            }
        } catch (Throwable ignored) {
        }
        return "Meloneko Settings";
    }

    @Nullable
    private static Drawable loadLogo(@NonNull Context context) {
        try {
            int resId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "meloneko_logo");
            if (resId != 0) return context.getDrawable(resId);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int resolveBackground(@NonNull Context context) {
        try {
            TypedArray a = context.obtainStyledAttributes(new int[]{android.R.attr.colorBackground});
            try {
                int color = a.getColor(0, 0);
                if ((color >>> 24) == 0xFF) return color;
            } finally {
                a.recycle();
            }
        } catch (Throwable ignored) {
        }
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES ? 0xFF0C1014 : Color.WHITE;
    }

    private static boolean isDark(int color) {
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);
        return (0.299 * r + 0.587 * g + 0.114 * b) < 128.0;
    }

    private static int dp(@NonNull Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    private static final class ChevronDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        ChevronDrawable(int color, float strokeWidth) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float d = Math.min(w, h) * 0.28f;
            path.reset();
            path.moveTo(cx - d * 0.45f, cy - d);
            path.lineTo(cx + d * 0.55f, cy);
            path.lineTo(cx - d * 0.45f, cy + d);
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class GearDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GearDrawable(int color, float strokeWidth) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float cx = getBounds().exactCenterX();
            float cy = getBounds().exactCenterY();
            float r = Math.min(getBounds().width(), getBounds().height()) * 0.3f;
            canvas.drawCircle(cx, cy, r * 0.72f, paint);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4.0;
                float x1 = cx + (float) Math.cos(a) * r * 0.78f;
                float y1 = cy + (float) Math.sin(a) * r * 0.78f;
                float x2 = cx + (float) Math.cos(a) * r * 1.25f;
                float y2 = cy + (float) Math.sin(a) * r * 1.25f;
                canvas.drawLine(x1, y1, x2, y2, paint);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
