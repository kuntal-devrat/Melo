/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.util.regex.Pattern;

/** Chat feed and Hova top-bar helpers for hiding "My AI" and "Team Snapchat". */
public final class UiChatList {
    private UiChatList() {}

    public static final int MY_AI = 1;
    public static final int TEAM_SNAPCHAT = 2;

    private static volatile int enabled;

    private static final Pattern MY_AI_ROW =
            Pattern.compile("(?:feedDisplayName|friendDisplayName)=My AI[,)]");
    private static final Pattern TEAM_ROW =
            Pattern.compile("(?:feedDisplayName|friendDisplayName)=Team Snapchat[,)]");

    public static void enable(int mask) {
        enabled |= mask;
    }

    public static boolean isPatched(int mask) {
        return (enabled & mask) != 0;
    }

    public static boolean shouldHideMyAi() {
        return SnapchatSettings.isHideMyAiEnabled((enabled & MY_AI) != 0);
    }

    /** Returns true when Lge7;->start() should skip the Hova top-bar GenAI button activator (case 1). */
    public static boolean shouldSkipHovaGenAi(int activatorCase) {
        return activatorCase == 1 && shouldHideMyAi();
    }

    private static boolean isHidden(Object feedRow) {
        if (feedRow == null) return false;
        boolean hideMyAi = shouldHideMyAi();
        boolean hideTeam = SnapchatSettings.isHideTeamEnabled((enabled & TEAM_SNAPCHAT) != 0);
        if (!hideMyAi && !hideTeam) return false;
        String text = feedRow.toString();
        return (hideMyAi && MY_AI_ROW.matcher(text).find())
                || (hideTeam && TEAM_ROW.matcher(text).find());
    }

    private static Object field(Object owner, String name) {
        try {
            Field f = owner.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(owner);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Called on every row bind with the row binder (Ljow;) and the row model (Lrow;).
     * Both hold their root View / feed model in field "m0" on Snapchat 14.36.1.0.
     * Rows are recycled, so always restore the visible state when not hidden.
     */
    public static void bind(Object binder, Object model) {
        if (binder == null || model == null) return;
        Object root = field(binder, "m0");
        if (root instanceof View) apply((View) root, field(model, "m0"));
    }

    static void apply(View itemRoot, Object feedRow) {
        if (itemRoot == null) return;
        boolean hide = isHidden(feedRow);
        ViewGroup.LayoutParams lp = itemRoot.getLayoutParams();
        if (lp != null) {
            int height = hide ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
            if (lp.height != height) {
                lp.height = height;
                itemRoot.setLayoutParams(lp);
            }
        }
        itemRoot.setVisibility(hide ? View.GONE : View.VISIBLE);
    }
}
