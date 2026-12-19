/*
 * Meloneko Snapchat runtime settings screen (Material You, AMOLED, risk warnings).
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Grouped settings screen opened from the launcher shortcut, themed with Material You / AMOLED. */
public final class SnapchatSettingsActivity extends Activity {
    private static final int WARNING_COLOR = 0xFFFF5449;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFF9EA0A8;
    private static final int TEXT_SECTION = 0xFF8E8E93;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        renderUi();
    }

    private void renderUi() {
        float d = getResources().getDisplayMetrics().density;
        SharedPreferences prefs = SnapchatSettings.prefs(this);

        boolean amoled = SnapchatSettings.isAmoledEnabled(this);
        boolean materialYou = SnapchatSettings.isMaterialYouEnabled(this);
        int bgColor = materialYou
                ? SnapchatMaterialYou.darkSurfaceBase(this, amoled)
                : (amoled ? 0xFF000000 : 0xFF0F1014);
        int cardColor = materialYou
                ? SnapchatMaterialYou.darkCardSurface(this, amoled)
                : (amoled ? 0xFF141416 : 0xFF1B1D24);
        int dividerColor = materialYou
                ? SnapchatMaterialYou.darkDividerColor(this, amoled)
                : 0xFF242428;
        int accent = SnapchatMaterialYou.accentColor(this);

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(bgColor);
            window.setNavigationBarColor(bgColor);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.setNavigationBarDividerColor(bgColor);
            }
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bgColor);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16, d), dp(18, d), dp(16, d), dp(12, d));

        TextView back = new TextView(this);
        back.setText("<");
        back.setTextColor(TEXT_PRIMARY);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setPadding(dp(6, d), dp(4, d), dp(16, d), dp(4, d));
        back.setOnClickListener(v -> finish());
        header.addView(back);

        TextView title = new TextView(this);
        title.setText("Meloneko settings");
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16, d), dp(4, d), dp(16, d), dp(28, d));

        // Appearance & Launch
        addSectionHeader(content, "APPEARANCE & LAUNCH", d);
        LinearLayout appCard = createCard(cardColor, d);
        addSwitchRow(appCard, prefs, SnapchatSettings.KEY_MATERIAL_YOU,
                "Material You theme",
                "Applies system wallpaper or custom seed colors across Snapchat surfaces.",
                null, SnapchatSettings.hasThemePatch(), false, d, dividerColor, true, this::renderUi);
        if (SnapchatSettings.hasThemePatch() && materialYou) {
            addSeedSwatchRow(appCard, prefs, accent, d, dividerColor);
        }
        addSwitchRow(appCard, prefs, SnapchatSettings.KEY_AMOLED,
                "AMOLED black theme",
                "Turns dark-mode backgrounds pure black (#000000).",
                null, SnapchatSettings.hasThemePatch(), true, d, dividerColor, true, this::renderUi);
        addSwitchRow(appCard, prefs, SnapchatSettings.KEY_OPEN_CHATS,
                "Open to Chats on launch",
                "Starts on the Chats tab instead of the Camera.",
                null, SnapchatSettings.hasOpenChatsPatch(), true, d, dividerColor, false, null);
        content.addView(appCard);

        // Tabs
        addSectionHeader(content, "NAVIGATION TABS", d);
        LinearLayout tabsCard = createCard(cardColor, d);
        addSwitchRow(tabsCard, prefs, SnapchatSettings.KEY_HIDE_MAP,
                "Hide Map tab",
                "Hides Map from the bar and blocks swiping to it.",
                null, UiTabs.isPatched(UiTabs.MAP), true, d, dividerColor, true, null);
        addSwitchRow(tabsCard, prefs, SnapchatSettings.KEY_HIDE_STORIES,
                "Hide Stories tab",
                "Hides Stories from the bar and blocks swiping to it.",
                null, UiTabs.isPatched(UiTabs.STORIES), true, d, dividerColor, true, null);
        addSwitchRow(tabsCard, prefs, SnapchatSettings.KEY_HIDE_SPOTLIGHT,
                "Hide Spotlight tab",
                "Hides Spotlight from the bar and blocks swiping to it.",
                null, UiTabs.isPatched(UiTabs.SPOTLIGHT), true, d, dividerColor, false, null);
        content.addView(tabsCard);

        // Chat & AI
        addSectionHeader(content, "CHAT & AI", d);
        LinearLayout chatCard = createCard(cardColor, d);
        addSwitchRow(chatCard, prefs, SnapchatSettings.KEY_HIDE_MY_AI,
                "Hide My AI",
                "Hides My AI in the chat list, top bar, and camera button.",
                null, UiChatList.isPatched(UiChatList.MY_AI), true, d, dividerColor, true, null);
        addSwitchRow(chatCard, prefs, SnapchatSettings.KEY_HIDE_TEAM,
                "Hide Team Snapchat",
                "Hides the Team Snapchat row in the chat list.",
                null, UiChatList.isPatched(UiChatList.TEAM_SNAPCHAT), true, d, dividerColor, false, null);
        content.addView(chatCard);

        // Media & Downloads
        addSectionHeader(content, "MEDIA & DOWNLOADS", d);
        LinearLayout mediaCard = createCard(cardColor, d);
        addSwitchRow(mediaCard, prefs, SnapchatSettings.KEY_DOWNLOAD_BUTTON,
                "1-click download button",
                "Shows a floating download button on Spotlight, Stories, and Snaps to save locally into Gallery without notifying.",
                "Higher account/DMCA risk if used to save private Snaps without consent.",
                SnapchatSettings.hasDownloadsPatch(), true, d, dividerColor, false, null);
        content.addView(mediaCard);

        // Privacy & Security (with risk warning)
        addSectionHeader(content, "PRIVACY & SECURITY", d);
        LinearLayout privacyCard = createCard(cardColor, d);
        addScreenshotBypassRow(privacyCard, prefs, d);
        content.addView(privacyCard);

        // Footer note
        TextView note = new TextView(this);
        note.setText("Force-stop and reopen Snapchat after toggling tab bar, top-bar My AI, or "
                + "screenshot bypass switches. Ad blocking and location permission removal are "
                + "selected when patching in Morphe Manager.");
        note.setTextColor(TEXT_SECONDARY);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setLineSpacing(dp(2, d), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(18, d);
        noteLp.leftMargin = dp(6, d);
        noteLp.rightMargin = dp(6, d);
        content.addView(note, noteLp);

        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setFitsSystemWindows(true);
        }
        setContentView(root);
    }

    private void addSeedSwatchRow(
            LinearLayout card,
            SharedPreferences prefs,
            int activeAccent,
            float d,
            int dividerColor
    ) {
        int currentSeed = SnapchatSettings.getSeedColor(this);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(dp(16, d), dp(4, d), dp(16, d), dp(14, d));

        for (int i = 0; i < SnapchatMaterialYou.SEED_PRESETS.length; i++) {
            final int seed = SnapchatMaterialYou.SEED_PRESETS[i];
            final String label = SnapchatMaterialYou.SEED_LABELS[i];
            boolean selected = seed == currentSeed;

            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.VERTICAL);
            chip.setGravity(Gravity.CENTER_HORIZONTAL);
            chip.setPadding(dp(6, d), dp(4, d), dp(6, d), dp(2, d));

            View dot = new View(this);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(seed == 0 ? activeAccent : seed);
            if (selected) {
                circle.setStroke(dp(2.5f, d), Color.WHITE);
            }
            dot.setBackground(circle);
            int size = dp(28, d);
            chip.addView(dot, new LinearLayout.LayoutParams(size, size));

            TextView tv = new TextView(this);
            tv.setText(label);
            tv.setTextColor(selected ? TEXT_PRIMARY : TEXT_SECONDARY);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tvLp.topMargin = dp(4, d);
            chip.addView(tv, tvLp);

            chip.setOnClickListener(v -> {
                if (prefs != null) {
                    prefs.edit().putInt(SnapchatSettings.KEY_SEED_COLOR, seed).apply();
                    renderUi();
                }
            });
            strip.addView(chip);
        }
        scroll.addView(strip);
        card.addView(scroll);
        addDivider(card, dividerColor, d);
    }

    private void addScreenshotBypassRow(LinearLayout card, SharedPreferences prefs, float d) {
        boolean available = SnapchatSettings.hasScreenshotBypassPatch();
        boolean current = available && SnapchatSettings.isScreenshotBypassEnabled();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16, d), dp(14, d), dp(14, d), dp(14, d));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        View badge = new View(this);
        badge.setBackground(new WarningBadgeDrawable(WARNING_COLOR, dp(16, d)));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(16, d), dp(16, d));
        badgeLp.rightMargin = dp(6, d);
        titleRow.addView(badge, badgeLp);

        TextView title = new TextView(this);
        title.setText("Disable screenshot detection");
        title.setTextColor(available ? TEXT_PRIMARY : TEXT_SECONDARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleRow.addView(title);
        textCol.addView(titleRow);

        TextView summary = new TextView(this);
        summary.setText(available
                ? "Blocks local screenshot and screen-recording detection callbacks and MediaStore observer."
                : "Blocks local screenshot and screen-recording detection. (patch not enabled)");
        summary.setTextColor(TEXT_SECONDARY);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(2, d);
        textCol.addView(summary, sumLp);

        TextView warn = new TextView(this);
        warn.setText("High account risk: Snapchat may detect or lock accounts using capture bypass.");
        warn.setTextColor(WARNING_COLOR);
        warn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams warnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        warnLp.topMargin = dp(4, d);
        textCol.addView(warn, warnLp);

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch toggle = new Switch(this);
        toggle.setEnabled(available);
        toggle.setChecked(current);
        if (available && prefs != null) {
            toggle.setOnClickListener(v -> {
                boolean wantOn = toggle.isChecked();
                if (!wantOn) {
                    SnapchatSettings.setScreenshotBypassEnabled(this, false);
                    return;
                }
                toggle.setChecked(false);
                new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle("Account risk warning")
                        .setMessage("Disabling screenshot and screen-recording detection carries a "
                                + "higher risk of account flags, temp locks, or bans on Snapchat.\n\n"
                                + "Only enable this on a test account at your own risk.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Enable anyway", (dialog, which) -> {
                            SnapchatSettings.setScreenshotBypassEnabled(this, true);
                            toggle.setChecked(true);
                        })
                        .show();
            });
            row.setOnClickListener(v -> toggle.performClick());
        }
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(row);
    }

    private void addSectionHeader(LinearLayout parent, String label, float d) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(TEXT_SECTION);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16, d);
        lp.bottomMargin = dp(6, d);
        lp.leftMargin = dp(8, d);
        parent.addView(tv, lp);
    }

    private LinearLayout createCard(int cardColor, float d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cardColor);
        bg.setCornerRadius(dp(16, d));
        card.setBackground(bg);
        return card;
    }

    private void addDivider(LinearLayout card, int color, float d) {
        View div = new View(this);
        div.setBackgroundColor(color);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(d * 0.6f)));
        divLp.leftMargin = dp(16, d);
        card.addView(div, divLp);
    }

    private void addSwitchRow(
            LinearLayout card,
            SharedPreferences prefs,
            String key,
            String titleText,
            String summaryText,
            String warningText,
            boolean available,
            boolean defaultVal,
            float d,
            int dividerColor,
            boolean showDivider,
            Runnable onChanged
    ) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16, d), dp(14, d), dp(14, d), dp(14, d));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(available ? TEXT_PRIMARY : TEXT_SECONDARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        textCol.addView(title);

        TextView summary = new TextView(this);
        summary.setText(available ? summaryText : summaryText + " (patch not enabled)");
        summary.setTextColor(TEXT_SECONDARY);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(2, d);
        textCol.addView(summary, sumLp);

        if (warningText != null) {
            TextView warn = new TextView(this);
            warn.setText(warningText);
            warn.setTextColor(WARNING_COLOR);
            warn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            LinearLayout.LayoutParams warnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            warnLp.topMargin = dp(4, d);
            textCol.addView(warn, warnLp);
        }

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch toggle = new Switch(this);
        toggle.setEnabled(available);
        toggle.setChecked(available && prefs != null && prefs.getBoolean(key, defaultVal));
        if (available && prefs != null) {
            toggle.setOnCheckedChangeListener((btn, checked) -> {
                prefs.edit().putBoolean(key, checked).apply();
                if (onChanged != null) onChanged.run();
            });
            row.setOnClickListener(v -> toggle.toggle());
        }
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(row);

        if (showDivider) {
            addDivider(card, dividerColor, d);
        }
    }

    private static int dp(float v, float density) {
        return Math.round(v * density);
    }

    /** Circular exclamation mark badge matching Instagram AccountRiskWarnings. */
    private static final class WarningBadgeDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int sizePx;

        WarningBadgeDrawable(int color, int sizePx) {
            this.sizePx = sizePx;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float u = Math.min(b.width(), b.height()) / 24f;
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * u);
            canvas.drawCircle(cx, cy, 9f * u, paint);
            canvas.drawLine(cx, cy - 4.2f * u, cx, cy + 0.6f * u, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy + 4.2f * u, 1.25f * u, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
