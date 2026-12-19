/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.morphe.extension.snapchat;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** UI and deck navigation helpers for the Snapchat tab bar (14.36.1.0). */
public final class UiTabs {
    private UiTabs() {}

    public static final int MAP = 1;
    public static final int STORIES = 2;
    public static final int SPOTLIGHT = 4;

    // Icon container view ids (14.36.1.0), read from int field "b" of each Ljmg0; tab spec.
    private static final int ID_MAP = 0x7f0b11c0;         // ngs_map_icon_container
    private static final int ID_STORIES = 0x7f0b11ba;     // ngs_community_icon_container
    private static final int ID_SPOTLIGHT_A = 0x7f0b11ca; // ngs_spotlight_icon_container
    private static final int ID_SPOTLIGHT_B = 0x7f0b11c8; // Letv;->q()Ljmg0;

    private static volatile int hidden;
    private static List<?> source;
    private static int sourceMask;
    private static List<Object> cached;

    public static synchronized void hide(int mask) {
        hidden |= mask;
    }

    public static boolean isPatched(int mask) {
        return (hidden & mask) != 0;
    }

    private static int effectiveHiddenMask() {
        int mask = 0;
        if (SnapchatSettings.isTabHidden(MAP, (hidden & MAP) != 0)) mask |= MAP;
        if (SnapchatSettings.isTabHidden(STORIES, (hidden & STORIES) != 0)) mask |= STORIES;
        if (SnapchatSettings.isTabHidden(SPOTLIGHT, (hidden & SPOTLIGHT) != 0)) mask |= SPOTLIGHT;
        return mask;
    }

    /** Filters the bottom tab bar specs according to patched + runtime-enabled tab hides. */
    public static synchronized List<Object> filter(List<?> tabs) {
        int active = effectiveHiddenMask();
        if (cached != null && tabs == source && active == sourceMask) {
            return cached;
        }
        List<Object> kept = new ArrayList<>();
        for (Object tab : tabs) {
            if ((active & maskOf(tab)) == 0) {
                kept.add(tab);
            }
        }
        source = tabs;
        sourceMask = active;
        cached = Collections.unmodifiableList(kept);
        return cached;
    }

    /** Returns true when a deck navigation destination page belongs to a hidden tab (blocks swipe). */
    public static boolean isHiddenPage(Object page) {
        if (page == null) return false;
        int active = effectiveHiddenMask();
        if (active == 0) return false;
        String name = page.getClass().getName();
        if ((active & MAP) != 0 && "gy90".equals(name)) return true;
        if ((active & STORIES) != 0 && "hmq".equals(name)) return true;
        if ((active & SPOTLIGHT) != 0 && ("vv01".equals(name) || "wv01".equals(name))) return true;
        return false;
    }

    private static int maskOf(Object tab) {
        try {
            Field f = tab.getClass().getDeclaredField("b");
            f.setAccessible(true);
            switch (f.getInt(tab)) {
                case ID_MAP: return MAP;
                case ID_STORIES: return STORIES;
                case ID_SPOTLIGHT_A:
                case ID_SPOTLIGHT_B: return SPOTLIGHT;
                default: return 0;
            }
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }
}
