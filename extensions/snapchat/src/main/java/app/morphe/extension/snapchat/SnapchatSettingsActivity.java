/*
 * Meloneko Snapchat runtime settings screen.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Clean grouped dark settings screen opened from the launcher shortcut. */
public final class SnapchatSettingsActivity extends Activity {
    private static final int BG_COLOR = 0xFF000000;
    private static final int CARD_COLOR = 0xFF141416;
    private static final int DIVIDER_COLOR = 0xFF242428;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFF9EA0A8;
    private static final int TEXT_SECTION = 0xFF8E8E93;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(BG_COLOR);
            window.setNavigationBarColor(BG_COLOR);
        }

        float d = getResources().getDisplayMetrics().density;
        SharedPreferences prefs = SnapchatSettings.prefs(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_COLOR);

        // Header bar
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
        LinearLayout appCard = createCard(d);
        addSwitchRow(appCard, prefs, SnapchatSettings.KEY_AMOLED,
                "AMOLED black theme",
                "Turns dark-mode backgrounds pure black (#000000).",
                SnapchatSettings.hasAmoledPatch(), true, d, true);
        addSwitchRow(appCard, prefs, SnapchatSettings.KEY_OPEN_CHATS,
                "Open to Chats on launch",
                "Starts on the Chats tab instead of the Camera.",
                SnapchatSettings.hasOpenChatsPatch(), true, d, false);
        content.addView(appCard);

        // Tabs
        addSectionHeader(content, "NAVIGATION TABS", d);
        LinearLayout tabsCard = createCard(d);
        addSwitchRow(tabsCard, prefs, SnapchatSettings.KEY_HIDE_MAP,
                "Hide Map tab",
                "Hides Map from the bar and blocks swiping to it.",
                UiTabs.isPatched(UiTabs.MAP), true, d, true);
        addSwitchRow(tabsCard, prefs, SnapchatSettings.KEY_HIDE_STORIES,
                "Hide Stories tab",
                "Hides Stories from the bar and blocks swiping to it.",
                UiTabs.isPatched(UiTabs.STORIES), true, d, true);
        addSwitchRow(tabsCard, prefs, SnapchatSettings.KEY_HIDE_SPOTLIGHT,
                "Hide Spotlight tab",
                "Hides Spotlight from the bar and blocks swiping to it.",
                UiTabs.isPatched(UiTabs.SPOTLIGHT), true, d, false);
        content.addView(tabsCard);

        // Chat & AI
        addSectionHeader(content, "CHAT & AI", d);
        LinearLayout chatCard = createCard(d);
        addSwitchRow(chatCard, prefs, SnapchatSettings.KEY_HIDE_MY_AI,
                "Hide My AI",
                "Hides My AI in the chat list, top bar, and camera button.",
                UiChatList.isPatched(UiChatList.MY_AI), true, d, true);
        addSwitchRow(chatCard, prefs, SnapchatSettings.KEY_HIDE_TEAM,
                "Hide Team Snapchat",
                "Hides the Team Snapchat row in the chat list.",
                UiChatList.isPatched(UiChatList.TEAM_SNAPCHAT), true, d, false);
        content.addView(chatCard);

        // Footer note
        TextView note = new TextView(this);
        note.setText("Force-stop and reopen Snapchat after toggling tab bar or top-bar My AI switches. "
                + "Ad blocking and location permission removal are selected at patch time in Morphe Manager.");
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

    private LinearLayout createCard(float d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD_COLOR);
        bg.setCornerRadius(dp(16, d));
        card.setBackground(bg);
        return card;
    }

    private void addSwitchRow(
            LinearLayout card,
            SharedPreferences prefs,
            String key,
            String titleText,
            String summaryText,
            boolean available,
            boolean defaultVal,
            float d,
            boolean addDivider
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

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch toggle = new Switch(this);
        toggle.setEnabled(available);
        toggle.setChecked(available && prefs != null && prefs.getBoolean(key, defaultVal));
        if (available && prefs != null) {
            toggle.setOnCheckedChangeListener((btn, checked) ->
                    prefs.edit().putBoolean(key, checked).apply());
            row.setOnClickListener(v -> toggle.toggle());
        }
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(row);

        if (addDivider) {
            View div = new View(this);
            div.setBackgroundColor(DIVIDER_COLOR);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(d * 0.6f)));
            divLp.leftMargin = dp(16, d);
            card.addView(div, divLp);
        }
    }

    private static int dp(float v, float density) {
        return Math.round(v * density);
    }
}
