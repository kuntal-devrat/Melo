/*
 * Copyright (C) 2026 HushGram / Hush+ contributors & Meloneko contributors
 * https://github.com/sherifrahim/HushPlus
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.userprofile;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.southstar21.extension.instagram.liquidglass.EdgeBlurView;

/**
 * Adds a modern cover photo header on Instagram profiles using the first post's grid photo
 * (with a blurred avatar fallback until a tile finishes loading or on accounts with no posts).
 * <p>
 * Pure view-layer styling over Instagram's existing profile header: every button keeps its
 * native behavior, and every mutation is tracked in an undo map so disabling the toggle
 * restores the stock profile cleanly.
 */
public final class ProfileCover {
    static final String APP_BAR = "tab_appbar";
    static final String HEADER = "profile_header_container";
    static final String HEADER_ROW = "row_profile_header";
    static final String AVATAR = "row_profile_header_imageview";
    static final String NAME = "profile_header_full_name_above_vanity";
    static final String BESIDE_NAME = "profile_header_pronouns_above_vanity";
    static final String COUNTS = "profile_header_metrics_full_width";
    static final String ACTIONS = "profile_header_actions_top_row";
    static final String TABS = "profile_tabs_container";
    static final String TOP_BAR = "profile_action_bar";
    static final String BAR_END = "right_action_bar_buttons";
    static final String PAGER = "profile_viewpager";
    static final String TILE = "image_button";
    static final String CLIP_TILE = "preview_clip_thumbnail";

    static final int ROOM_DP = 92;
    static final int NAME_SP = 27;
    static final float COUNT_SP = 13.5f;
    static final float COUNT_LEAST_SP = 10.5f;
    static final int PAST_BUTTONS_DP = 20;
    static final int FROST_DP = 28;
    static final int MELT_DP = 20;
    static final long SETTLED_MS = 300L;
    static final long LOOK_MS = 20_000L;
    static final int MOST_FAILURES = 5;
    static final int SMALL = 24;
    static final int LARGE = 720;
    static final int LARGEST = 1440;
    static final int CHIP_GAP_DP = 8;
    static final int CHIP_LEAST_DP = 16;
    static final int MOST_REPEATS = 2;

    private static final String IGDS_BUTTON = "com.instagram.igds.components.button.IgdsButton";
    private static final ViewOutlineProvider PILL_OUTLINE = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            outline.setAlpha(0f);
        }
    };

    private static final Map<String, Integer> ID_CACHE = new HashMap<>();
    private static final Map<Activity, Watcher> WATCHERS = new WeakHashMap<>();
    private static final Map<View, Page> PAGES = new WeakHashMap<>();
    private static volatile boolean registered;

    private ProfileCover() {
    }

    public static void register() {
        if (registered) return;
        try {
            Context ctx = Utils.getContext();
            if (ctx == null) return;
            Context appCtx = ctx.getApplicationContext();
            if (!(appCtx instanceof Application)) return;
            registered = true;
            ((Application) appCtx).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
                @Override public void onActivityStarted(Activity activity) {}

                @Override
                public void onActivityResumed(Activity activity) {
                    if (isInstagramActivity(activity)) {
                        attach(activity);
                    }
                }

                @Override
                public void onActivityPaused(Activity activity) {
                    detach(activity, false);
                }

                @Override public void onActivityStopped(Activity activity) {}
                @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}

                @Override
                public void onActivityDestroyed(Activity activity) {
                    detach(activity, true);
                }
            });
        } catch (Throwable t) {
            Logger.printException(() -> "ProfileCover register failed", t);
        }
    }

    private static boolean isInstagramActivity(@Nullable Activity activity) {
        return activity != null && activity.getClass().getName().startsWith("com.instagram.");
    }

    private static void attach(@NonNull Activity activity) {
        Window window = activity.getWindow();
        if (window == null) return;
        View decor = window.getDecorView();
        if (decor == null) return;
        Watcher watcher = WATCHERS.get(activity);
        if (watcher == null) {
            watcher = new Watcher(activity, decor);
            WATCHERS.put(activity, watcher);
        }
        watcher.install();
    }

    private static void detach(@NonNull Activity activity, boolean destroyPages) {
        Watcher watcher = WATCHERS.remove(activity);
        if (watcher != null) {
            watcher.uninstall();
        }
        if (destroyPages) {
            putBackForActivity(activity);
        }
    }

    private static void putBackForActivity(@NonNull Activity activity) {
        List<View> toRemove = new ArrayList<>();
        for (Map.Entry<View, Page> entry : PAGES.entrySet()) {
            Page page = entry.getValue();
            if (page != null && page.owner.get() == activity) {
                page.takeOff();
                toRemove.add(entry.getKey());
            }
        }
        for (View key : toRemove) {
            PAGES.remove(key);
        }
    }

    static boolean isEnabled() {
        return SharedPref.getBooleanPref(Settings.PROFILE_COVER_PHOTO);
    }

    private static void putAllBack() {
        if (PAGES.isEmpty()) return;
        for (Page page : new ArrayList<>(PAGES.values())) {
            if (page != null) page.takeOff();
        }
        PAGES.clear();
    }

    static final class Watcher implements ViewTreeObserver.OnPreDrawListener,
            ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener {
        private final WeakReference<Activity> activityRef;
        private final WeakReference<View> decorRef;
        private boolean preDrawAdded;
        private boolean globalLayoutAdded;
        private boolean attachListenerAdded;
        private boolean dirty = true;
        private boolean broken;
        private int repeats;

        Watcher(@NonNull Activity activity, @NonNull View decor) {
            this.activityRef = new WeakReference<>(activity);
            this.decorRef = new WeakReference<>(decor);
        }

        void install() {
            View decor = decorRef.get();
            if (decor == null) return;
            if (!attachListenerAdded) {
                decor.addOnAttachStateChangeListener(this);
                attachListenerAdded = true;
            }
            if (decor.isAttachedToWindow()) {
                addObserverListeners(decor);
            }
        }

        void uninstall() {
            View decor = decorRef.get();
            if (decor == null) return;
            if (attachListenerAdded) {
                decor.removeOnAttachStateChangeListener(this);
                attachListenerAdded = false;
            }
            removeObserverListeners(decor);
        }

        private void addObserverListeners(@NonNull View decor) {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            if (!observer.isAlive()) return;
            if (!preDrawAdded) {
                observer.addOnPreDrawListener(this);
                preDrawAdded = true;
            }
            if (!globalLayoutAdded) {
                observer.addOnGlobalLayoutListener(this);
                globalLayoutAdded = true;
            }
        }

        private void removeObserverListeners(@NonNull View decor) {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            if (observer.isAlive()) {
                if (preDrawAdded) observer.removeOnPreDrawListener(this);
                if (globalLayoutAdded) observer.removeOnGlobalLayoutListener(this);
            }
            preDrawAdded = false;
            globalLayoutAdded = false;
        }

        boolean isPreDrawAdded() {
            return preDrawAdded;
        }

        boolean isGlobalLayoutAdded() {
            return globalLayoutAdded;
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View v) {
            dirty = true;
            addObserverListeners(v);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View v) {
            removeObserverListeners(v);
        }

        @Override
        public void onGlobalLayout() {
            dirty = true;
        }

        @Override
        public boolean onPreDraw() {
            if (broken) return true;
            Activity owner = activityRef.get();
            View decor = decorRef.get();
            if (owner == null || decor == null || owner.isFinishing() || owner.isDestroyed()) {
                uninstall();
                return true;
            }
            try {
                if (!isEnabled()) {
                    putAllBack();
                    dirty = false;
                    repeats = 0;
                    return true;
                }
                boolean laidOut = dirty;
                dirty = false;
                boolean again = false;
                if (laidOut) {
                    for (View bar : appBars(decor)) {
                        Page page = PAGES.get(bar);
                        if (page != null && page.shape != screenShape(bar)) {
                            page.takeOff();
                            PAGES.remove(bar);
                            page = null;
                        }
                        if (page == null) {
                            page = Page.of(owner, (ViewGroup) bar);
                            if (page == null) continue;
                            PAGES.put(bar, page);
                        }
                        again |= page.dress();
                    }
                }
                for (Map.Entry<View, Page> entry : new ArrayList<>(PAGES.entrySet())) {
                    Page page = entry.getValue();
                    if (page == null) {
                        PAGES.remove(entry.getKey());
                        continue;
                    }
                    if (!page.appBar.isAttachedToWindow()) {
                        page.takeOff();
                        PAGES.remove(entry.getKey());
                        continue;
                    }
                    if (page.owner.get() == owner) {
                        page.frame();
                    }
                }
                repeats = again ? repeats + 1 : 0;
                // Returning false cancels the frame draw; cap repeats so a shifting layout never freezes.
                return !(again && repeats <= MOST_REPEATS);
            } catch (Throwable t) {
                broken = true;
                Logger.printException(() -> "ProfileCover preDraw failed", t);
                putBackForActivity(owner);
                return true;
            }
        }
    }

    /** Finds visible profile {@code tab_appbar} containers containing {@code row_profile_header}. */
    private static List<View> appBars(@NonNull View root) {
        List<View> found = new ArrayList<>(1);
        int wanted = id(root, APP_BAR);
        if (wanted == 0) return found;
        ArrayDeque<View> pending = new ArrayDeque<>();
        pending.add(root);
        for (int seen = 0; !pending.isEmpty() && seen < 400; seen++) {
            View view = pending.poll();
            if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE) continue;
            if (view.getId() == wanted) {
                if (in(view, HEADER_ROW) != null) found.add(view);
                continue;
            }
            if (view.getParent() instanceof View) {
                View parent = (View) view.getParent();
                if (view.getWidth() > 0 && (view.getLeft() >= parent.getWidth() || view.getRight() <= 0)) {
                    continue;
                }
            }
            String name = view.getClass().getName();
            if (name.startsWith("com.facebook.litho.") || name.startsWith("androidx.compose.")) continue;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) pending.add(child);
            }
        }
        return found;
    }

    private static int id(@NonNull View view, @NonNull String name) {
        synchronized (ID_CACHE) {
            Integer cached = ID_CACHE.get(name);
            if (cached != null) return cached;
        }
        int resolved = 0;
        try {
            resolved = ResourceUtils.getIdentifier(ResourceType.ID, name);
        } catch (Throwable ignored) {
        }
        if (resolved == 0) {
            try {
                Context context = view.getContext();
                resolved = context.getResources().getIdentifier(name, "id", context.getPackageName());
            } catch (Throwable ignored) {
            }
        }
        if (resolved != 0) {
            synchronized (ID_CACHE) {
                ID_CACHE.put(name, resolved);
            }
        }
        return resolved;
    }

    @Nullable
    static View in(@NonNull View view, @NonNull String name) {
        int resolved = id(view, name);
        return resolved == 0 ? null : view.findViewById(resolved);
    }

    static int screenShape(@NonNull View view) {
        return screenShape(view.getResources().getConfiguration());
    }

    static int screenShape(@NonNull Configuration config) {
        int shape = config.screenWidthDp;
        shape = 31 * shape + config.screenHeightDp;
        shape = 31 * shape + config.densityDpi;
        shape = 31 * shape + Float.floatToIntBits(config.fontScale);
        return 31 * shape + (config.uiMode & Configuration.UI_MODE_NIGHT_MASK);
    }

    /** Computes the total height of the top EdgeBlurView spanning status bar, header, and feather tail. */
    static int computeTopBlurHeight(int abovePx, int barHeightPx, int extraTailPx) {
        return Math.max(0, abovePx) + Math.max(0, barHeightPx) + Math.max(0, extraTailPx);
    }

    /**
     * Computes the visible blur extent (measured from the top of the status bar) so the blur
     * fades cleanly above {@code tabsTopInRoot} and never smears over the profile tab icons.
     */
    static int computeTopBlurExtent(int abovePx, int barBottomPx, int extraTailPx, int tabsTopInRoot) {
        int safeAbove = Math.max(0, abovePx);
        int maxBottom = Math.max(0, barBottomPx) + Math.max(0, extraTailPx);
        int clampedBottom = Math.min(maxBottom, tabsTopInRoot);
        return Math.max(0, clampedBottom + safeAbove);
    }

    /**
     * Returns true when a {@code ViewPager} child sits inside the visible viewport.
     * Comparing {@code childLeft} against {@code 0} breaks when {@code NestableViewPager}
     * keeps the active page at a non-zero offset (for example {@code -width}) with matching {@code scrollX}.
     */
    static boolean isCurrentPagerPage(int childLeft, int childWidth, int pagerScrollX, int pagerWidth) {
        if (childWidth <= 0) return false;
        int relativeLeft = childLeft - pagerScrollX;
        int tolerance = Math.max(1, pagerWidth / 2);
        return Math.abs(relativeLeft) < tolerance;
    }

    static float topIn(@NonNull View view, @NonNull View above) {
        float top = 0f;
        for (View step = view; step != null && step != above; ) {
            top += step.getY();
            step = step.getParent() instanceof View ? (View) step.getParent() : null;
        }
        return top;
    }

    /** Returns the largest font size in {@code [least, size]} that fits {@code measured} within {@code wide}. */
    static float fits(float size, float least, float measured, float wide) {
        if (measured <= 0f || wide <= 0f || measured <= wide) return size;
        return Math.max(least, size * wide / measured);
    }

    static boolean isDarkMode(@NonNull View view) {
        try {
            Context ctx = view.getContext();
            int attrId = ResourceUtils.getAttrIdentifier("igds_color_primary_background");
            if (ctx != null && attrId != 0) {
                TypedValue value = new TypedValue();
                if (ctx.getTheme().resolveAttribute(attrId, value, true)) {
                    int color = 0;
                    if (value.resourceId != 0) {
                        color = ctx.getColor(value.resourceId);
                    } else if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                            && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                        color = value.data;
                    }
                    if (Color.alpha(color) > 0) {
                        return Color.luminance(color) < 0.5f;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return isDarkModeFromConfig(
                view.getResources() == null ? null : view.getResources().getConfiguration());
    }

    static boolean isDarkModeFromConfig(@Nullable Configuration config) {
        if (config == null) return false;
        return (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    static int pillFillColor(boolean solid, boolean night) {
        if (solid) {
            return night ? Color.WHITE : 0xFF0C1014;
        }
        return night ? 0xB31C1E21 : 0xD9F0F2F5;
    }

    static int pillStrokeColor(boolean solid, boolean night) {
        if (solid) return Color.TRANSPARENT;
        return night ? 0x40FFFFFF : 0x2E000000;
    }

    static int pillInkColor(boolean solid, boolean night) {
        return solid == night ? 0xFF0C1014 : Color.WHITE;
    }

    @NonNull
    static String igdsPillStyle(boolean solid, boolean night) {
        if (!solid) return "SECONDARY";
        return night ? "ALWAYS_WHITE" : "PRIMARY";
    }

    /** Tracks and styles one profile screen instance. */
    static final class Page {
        final WeakReference<Activity> owner;
        final ViewGroup appBar;
        final ViewGroup header;
        final View row;
        final View topBar;
        final ViewGroup root;
        final View content;
        final boolean night;
        final float density;
        final int shape;

        private final Map<Object, Runnable> undo = new LinkedHashMap<>();
        @Nullable private ProfileCoverPhoto photo;
        @Nullable private EdgeBlurView topBlur;
        private int topAbove;
        private float lastScrolled = Float.NaN;
        int[] lastTileSample = new int[0];
        int[] capturedTileSample = new int[0];
        int[] lastAvatarSample = new int[0];
        boolean tileCaptured;
        boolean avatarUsed;
        boolean copying;
        boolean giveUp;
        private long lookFrom;
        private long lookedAt;
        private boolean sawTile;
        int failures;
        private final Runnable lookAgain = this::lookForPhoto;

        private Page(
                @NonNull Activity owner,
                @NonNull ViewGroup appBar,
                @NonNull ViewGroup header,
                @NonNull View row,
                @NonNull View topBar,
                @NonNull ViewGroup root,
                @NonNull View content
        ) {
            this.owner = new WeakReference<>(owner);
            this.appBar = appBar;
            this.header = header;
            this.row = row;
            this.topBar = topBar;
            this.root = root;
            this.content = content;
            this.night = isDarkMode(appBar);
            this.density = appBar.getResources().getDisplayMetrics().density;
            this.shape = screenShape(appBar);
        }

        @Nullable
        static Page of(@NonNull Activity owner, @NonNull ViewGroup appBar) {
            View header = in(appBar, HEADER);
            View row = in(appBar, HEADER_ROW);
            if (!(header instanceof ViewGroup) || row == null) return null;
            View child = appBar;
            for (ViewParent up = appBar.getParent(); up instanceof ViewGroup; up = up.getParent()) {
                ViewGroup group = (ViewGroup) up;
                int barId = id(group, TOP_BAR);
                if (barId != 0 && group instanceof FrameLayout) {
                    for (int i = 0; i < group.getChildCount(); i++) {
                        View topBar = group.getChildAt(i);
                        if (topBar != null && topBar.getId() == barId) {
                            return new Page(owner, appBar, (ViewGroup) header, row, topBar, group, child);
                        }
                    }
                }
                child = group;
            }
            return null;
        }

        boolean dress() {
            if (!topBar.isShown() || topBar.getHeight() <= 0 || row.getWidth() <= 0) return false;
            if (!isEnabled()) {
                takeOff();
                return false;
            }
            boolean again = false;
            if (photo == null) {
                photo = new ProfileCoverPhoto(night);
                Drawable ownAppBarBg = appBar.getBackground();
                appBar.setBackground(photo);
                undo.put(appBar, () -> appBar.setBackground(ownAppBarBg));

                Drawable ownBarBg = topBar.getBackground();
                topBar.setBackground(null);
                undo.put(topBar, () -> topBar.setBackground(ownBarBg));
                open();
                ensureTopBlur();
            } else {
                if (appBar.getBackground() != photo) appBar.setBackground(photo);
                if (topBar.getBackground() != null) topBar.setBackground(null);
                ensureTopBlur();
            }
            clear(header, 0);
            clear(topBar, 1);
            clear(content, 1);
            again |= room();
            name();
            again |= counts();
            again |= chip();
            buttons();
            place();
            lookForPhoto();
            return again;
        }

        private void open() {
            for (ViewParent up = appBar.getParent(); up instanceof ViewGroup; up = up.getParent()) {
                ViewGroup group = (ViewGroup) up;
                boolean children = group.getClipChildren();
                boolean padding = group.getClipToPadding();
                if (!children && !padding) continue;
                group.setClipChildren(false);
                group.setClipToPadding(false);
                undo.put(group, () -> {
                    group.setClipChildren(children);
                    group.setClipToPadding(padding);
                });
            }
        }

        private void clear(@NonNull View view, int skip) {
            if (view.getWidth() < root.getWidth() * 0.9f) return;
            Drawable background = view.getBackground();
            if (skip == 0 && background != null && background != photo) {
                view.setBackground(null);
                if (!undo.containsKey(view)) {
                    undo.put(view, () -> view.setBackground(background));
                }
            }
            if (!(view instanceof ViewGroup) || view.getId() == id(view, TABS) || view == appBar) return;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount() && view != content; i++) {
                View child = group.getChildAt(i);
                if (child != null) clear(child, Math.max(0, skip - 1));
            }
        }

        private boolean room() {
            int top = Math.round(ROOM_DP * density);
            if (header.getPaddingTop() == top) return false;
            int own = header.getPaddingTop();
            header.setPadding(header.getPaddingLeft(), top, header.getPaddingRight(), header.getPaddingBottom());
            undo.computeIfAbsent("room", k -> () ->
                    header.setPadding(header.getPaddingLeft(), own, header.getPaddingRight(), header.getPaddingBottom()));
            return true;
        }

        private void name() {
            View view = in(row, NAME);
            if (!(view instanceof TextView) || view.getVisibility() != View.VISIBLE) return;
            TextView name = (TextView) view;
            View beside = in(row, BESIDE_NAME);
            if (beside != null && (beside.getVisibility() != View.VISIBLE || beside.getWidth() <= 0
                    || beside.getTop() >= name.getBottom() || beside.getBottom() <= name.getTop())) {
                beside = null;
            }
            float wide = row.getWidth() - name.getLeft() - 16f * density
                    - (beside == null ? 0f : beside.getWidth() + 8f * density);
            if (wide <= 0f || name.getWidth() <= 0 || name.getTextSize() <= 0f) return;
            if (!undo.containsKey(name)) {
                Typeface face = name.getTypeface();
                undo.put(name, () -> {
                    name.setTypeface(face);
                    name.setScaleX(1f);
                    name.setScaleY(1f);
                    name.resetPivot();
                });
                name.setTypeface(Typeface.DEFAULT_BOLD);
            }
            float scaled = name.getResources().getDisplayMetrics().scaledDensity;
            float scale = Math.max(1f, Math.min(NAME_SP * scaled / name.getTextSize(), wide / name.getWidth()));
            boolean rtl = name.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            if (beside != null) {
                View label = beside;
                float along = name.getWidth() * (scale - 1f) * (rtl ? -1f : 1f);
                float up = -(scale - 1f) * name.getPaint().descent();
                if (label.getTranslationX() != along) label.setTranslationX(along);
                if (label.getTranslationY() != up) label.setTranslationY(up);
                ColorStateList grey = label instanceof TextView ? ((TextView) label).getTextColors() : null;
                int ink = night ? 0xCCFFFFFF : 0xB3000000;
                if (grey != null && grey.getDefaultColor() != ink) {
                    ((TextView) label).setTextColor(ink);
                }
                undo.putIfAbsent("beside", () -> {
                    if (grey != null && label instanceof TextView) {
                        ((TextView) label).setTextColor(grey);
                    }
                    label.setTranslationX(0f);
                    label.setTranslationY(0f);
                });
            }
            name.setPivotX(rtl ? name.getWidth() : 0f);
            name.setPivotY(name.getHeight());
            if (name.getScaleX() != scale) {
                name.setScaleX(scale);
                name.setScaleY(scale);
            }
        }

        private boolean counts() {
            View view = in(row, COUNTS);
            if (!(view instanceof ViewGroup)) return false;
            ViewGroup counts = (ViewGroup) view;
            float scaled = counts.getResources().getDisplayMetrics().scaledDensity;
            float gap = 3f * density;
            float between = 11f * density;
            List<TextView[]> pairs = new ArrayList<>();
            float measured = 0f;
            for (int i = 0; i < counts.getChildCount(); i++) {
                View each = counts.getChildAt(i);
                if (!(each instanceof LinearLayout) || ((ViewGroup) each).getChildCount() != 2
                        || each.getVisibility() != View.VISIBLE) {
                    continue;
                }
                View value = ((ViewGroup) each).getChildAt(0);
                View word = ((ViewGroup) each).getChildAt(1);
                if (!(value instanceof TextView) || !(word instanceof TextView)) continue;
                pairs.add(new TextView[]{(TextView) value, (TextView) word});
                for (TextView text : new TextView[]{(TextView) value, (TextView) word}) {
                    TextPaint paint = new TextPaint(text.getPaint());
                    paint.setTextSize(COUNT_SP * scaled);
                    CharSequence label = text.getText();
                    if (label != null) {
                        measured += paint.measureText(label, 0, label.length());
                    }
                }
            }
            if (pairs.isEmpty()) return false;
            float wide = row.getWidth() - counts.getLeft() - 18f * density
                    - pairs.size() * gap - (pairs.size() - 1) * between;
            float size = fits(COUNT_SP * scaled, COUNT_LEAST_SP * scaled, measured, wide);
            boolean changed = false;
            for (int i = 0; i < pairs.size(); i++) {
                TextView value = pairs.get(i)[0];
                TextView word = pairs.get(i)[1];
                LinearLayout both = (LinearLayout) value.getParent();
                if (both.getOrientation() == LinearLayout.HORIZONTAL
                        && Math.abs(value.getTextSize() - size) < 0.5f) {
                    continue;
                }
                if (!(value.getLayoutParams() instanceof LinearLayout.LayoutParams)
                        || !(word.getLayoutParams() instanceof LinearLayout.LayoutParams)) {
                    continue;
                }
                changed = true;
                LinearLayout.LayoutParams place = both.getLayoutParams() instanceof LinearLayout.LayoutParams
                        ? (LinearLayout.LayoutParams) both.getLayoutParams() : null;
                LinearLayout.LayoutParams valuePlace = (LinearLayout.LayoutParams) value.getLayoutParams();
                LinearLayout.LayoutParams wordPlace = (LinearLayout.LayoutParams) word.getLayoutParams();
                int[] own = {
                        both.getOrientation(), both.getGravity(),
                        place == null ? 0 : place.width,
                        wordPlace.getMarginStart(), valuePlace.getMarginStart(),
                        value.getPaddingLeft(), value.getPaddingRight(),
                        word.getPaddingLeft(), word.getPaddingRight(),
                        both.getPaddingLeft(), both.getPaddingRight(),
                        valuePlace.width, wordPlace.width
                };
                float[] weights = {valuePlace.weight, wordPlace.weight};
                float weight = place == null ? 0f : place.weight;
                float valueSize = value.getTextSize();
                float wordSize = word.getTextSize();
                AutoSizeState valueAutoSize = AutoSizeState.capture(value);
                AutoSizeState wordAutoSize = AutoSizeState.capture(word);
                undo.computeIfAbsent(both, k -> () -> {
                    both.setOrientation(own[0]);
                    both.setGravity(own[1]);
                    if (place != null) {
                        place.width = own[2];
                        place.weight = weight;
                    }
                    valuePlace.width = own[11];
                    wordPlace.width = own[12];
                    valuePlace.weight = weights[0];
                    wordPlace.weight = weights[1];
                    wordPlace.setMarginStart(own[3]);
                    valuePlace.setMarginStart(own[4]);
                    both.setPadding(own[9], both.getPaddingTop(), own[10], both.getPaddingBottom());
                    value.setPadding(own[5], value.getPaddingTop(), own[6], value.getPaddingBottom());
                    word.setPadding(own[7], word.getPaddingTop(), own[8], word.getPaddingBottom());
                    value.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                    word.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                    value.setTextSize(TypedValue.COMPLEX_UNIT_PX, valueSize);
                    word.setTextSize(TypedValue.COMPLEX_UNIT_PX, wordSize);
                    valueAutoSize.restore(value);
                    wordAutoSize.restore(word);
                    both.requestLayout();
                });
                both.setOrientation(LinearLayout.HORIZONTAL);
                both.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                if (place != null) {
                    place.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    place.weight = 0f;
                }
                both.setPadding(0, both.getPaddingTop(), 0, both.getPaddingBottom());
                value.setPadding(0, value.getPaddingTop(), 0, value.getPaddingBottom());
                word.setPadding(0, word.getPaddingTop(), 0, word.getPaddingBottom());
                valuePlace.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                wordPlace.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                valuePlace.weight = 0f;
                wordPlace.weight = 0f;
                valuePlace.setMarginStart(i == 0 ? 0 : Math.round(between));
                wordPlace.setMarginStart(Math.round(gap));
                value.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                word.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                value.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
                word.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
                both.requestLayout();
            }
            return changed;
        }

        private boolean chip() {
            View counts = in(row, COUNTS);
            if (counts == null || !(counts.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return false;
            ViewGroup.MarginLayoutParams place = (ViewGroup.MarginLayoutParams) counts.getLayoutParams();
            Runnable back = undo.get("chip");
            boolean has = counts.getPaddingBottom() >= CHIP_LEAST_DP * density;
            if (has == (back != null)) return false;
            if (back != null) {
                undo.remove("chip");
                back.run();
                return true;
            }
            int own = place.bottomMargin;
            undo.put("chip", () -> {
                place.bottomMargin = own;
                counts.requestLayout();
            });
            place.bottomMargin = own + Math.round(CHIP_GAP_DP * density);
            counts.requestLayout();
            return true;
        }

        private void buttons() {
            View view = in(header, ACTIONS);
            if (view instanceof ViewGroup) {
                ViewGroup actions = (ViewGroup) view;
                boolean first = true;
                for (int i = 0; i < actions.getChildCount(); i++) {
                    View each = actions.getChildAt(i);
                    if (each == null || each.getVisibility() != View.VISIBLE || each.getWidth() <= 0) continue;
                    View button = findButton(each);
                    if (button == null) continue;
                    pill(button, first);
                    first = false;
                }
            }
            View ends = in(topBar, BAR_END);
            if (ends instanceof ViewGroup) {
                ViewGroup endGroup = (ViewGroup) ends;
                for (int i = 0; i < endGroup.getChildCount(); i++) {
                    View whole = endGroup.getChildAt(i);
                    if (whole == null) continue;
                    View button = findButton(whole);
                    if (button instanceof TextView && !TextUtils.isEmpty(((TextView) button).getText())) {
                        pill(button, true);
                        float over = topBar.getHeight() / 2f
                                - (topIn(button, topBar) - whole.getTranslationY() + button.getHeight() / 2f);
                        if (button.getHeight() > 0 && Math.abs(over) < 10f * density
                                && whole.getTranslationY() != over) {
                            float ownTranslationY = whole.getTranslationY();
                            whole.setTranslationY(over);
                            undo.putIfAbsent("follow:" + System.identityHashCode(whole),
                                    () -> whole.setTranslationY(ownTranslationY));
                        }
                    }
                }
            }
        }

        @Nullable
        private View findButton(@NonNull View each) {
            if (each.getBackground() != null || each instanceof TextView
                    || IGDS_BUTTON.equals(each.getClass().getName())) {
                return each;
            }
            if (!(each instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) each;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE) continue;
                View found = findButton(child);
                if (found != null) return found;
            }
            return null;
        }

        private void pill(@NonNull View button, boolean solid) {
            int ink = pillInkColor(solid, night);
            if (IGDS_BUTTON.equals(button.getClass().getName())) {
                Object style = applyIgdsStyle(button, igdsPillStyle(solid, night));
                ViewOutlineProvider outline = button.getOutlineProvider();
                boolean cut = button.getClipToOutline();
                undo.putIfAbsent(button, () -> {
                    if (style != null) setIgdsStyle(button, style);
                    button.setOutlineProvider(outline);
                    button.setClipToOutline(cut);
                });
                if (button.getOutlineProvider() != PILL_OUTLINE) button.setOutlineProvider(PILL_OUTLINE);
                if (!button.getClipToOutline()) button.setClipToOutline(true);
                return;
            }
            Drawable currentBg = button.getBackground();
            if (!(currentBg instanceof Pill)
                    || ((Pill) currentBg).solid != solid
                    || ((Pill) currentBg).night != night) {
                Drawable own = button.getBackground();
                List<Runnable> restore = new ArrayList<>();
                restore.add(() -> button.setBackground(own));
                ArrayDeque<View> pending = new ArrayDeque<>();
                pending.add(button);
                while (!pending.isEmpty()) {
                    View next = pending.poll();
                    if (next instanceof TextView) {
                        TextView tv = (TextView) next;
                        ColorStateList color = tv.getTextColors();
                        ColorStateList compoundTint = tv.getCompoundDrawableTintList();
                        Drawable[] rel = tv.getCompoundDrawablesRelative().clone();
                        ColorFilter[] relFilters = captureColorFilters(rel);
                        Drawable[] abs = tv.getCompoundDrawables().clone();
                        ColorFilter[] absFilters = captureColorFilters(abs);
                        restore.add(() -> {
                            tv.setTextColor(color);
                            tv.setCompoundDrawableTintList(compoundTint);
                            restoreColorFilters(rel, relFilters);
                            restoreColorFilters(abs, absFilters);
                        });
                    } else if (next instanceof ImageView) {
                        ImageView iv = (ImageView) next;
                        ColorStateList imageTint = iv.getImageTintList();
                        ColorFilter colorFilter = iv.getColorFilter();
                        restore.add(() -> {
                            iv.setImageTintList(imageTint);
                            if (colorFilter != null) {
                                iv.setColorFilter(colorFilter);
                            } else {
                                iv.clearColorFilter();
                            }
                        });
                    }
                    if (next instanceof ViewGroup) {
                        ViewGroup group = (ViewGroup) next;
                        for (int i = 0; i < group.getChildCount(); i++) {
                            View child = group.getChildAt(i);
                            if (child != null) pending.add(child);
                        }
                    }
                }
                undo.putIfAbsent(button, () -> {
                    for (Runnable step : restore) step.run();
                });
                button.setBackground(new Pill(solid, night, density));
            }
            ColorStateList inkList = ColorStateList.valueOf(ink);
            ArrayDeque<View> pending = new ArrayDeque<>();
            pending.add(button);
            while (!pending.isEmpty()) {
                View next = pending.poll();
                if (next instanceof TextView) {
                    TextView tv = (TextView) next;
                    if (tv.getCurrentTextColor() != ink) {
                        tv.setTextColor(ink);
                    }
                    if (hasTintableCompoundDrawable(tv)) {
                        if (tv.getCompoundDrawableTintList() == null
                                || tv.getCompoundDrawableTintList().getDefaultColor() != ink) {
                            tv.setCompoundDrawableTintList(inkList);
                        }
                        tintCompoundDrawables(tv, ink);
                    }
                } else if (next instanceof ImageView) {
                    ImageView iv = (ImageView) next;
                    Drawable drawable = iv.getDrawable();
                    if (drawable != null && !(drawable instanceof BitmapDrawable)) {
                        if (iv.getImageTintList() == null
                                || iv.getImageTintList().getDefaultColor() != ink) {
                            iv.setImageTintList(inkList);
                        }
                        if (iv.getColorFilter() != null) {
                            iv.clearColorFilter();
                        }
                    }
                }
                if (next instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) next;
                    for (int i = 0; i < group.getChildCount(); i++) {
                        View child = group.getChildAt(i);
                        if (child != null) pending.add(child);
                    }
                }
            }
        }

        private static boolean hasTintableCompoundDrawable(@NonNull TextView tv) {
            for (Drawable d : tv.getCompoundDrawablesRelative()) {
                if (d != null && !(d instanceof BitmapDrawable)) return true;
            }
            for (Drawable d : tv.getCompoundDrawables()) {
                if (d != null && !(d instanceof BitmapDrawable)) return true;
            }
            return false;
        }

        private static ColorFilter[] captureColorFilters(@NonNull Drawable[] drawables) {
            ColorFilter[] filters = new ColorFilter[drawables.length];
            for (int i = 0; i < drawables.length; i++) {
                if (drawables[i] != null) filters[i] = drawables[i].getColorFilter();
            }
            return filters;
        }

        private static void restoreColorFilters(@NonNull Drawable[] drawables, @NonNull ColorFilter[] filters) {
            for (int i = 0; i < drawables.length; i++) {
                if (drawables[i] != null) drawables[i].setColorFilter(filters[i]);
            }
        }

        private static void tintCompoundDrawables(@NonNull TextView tv, int ink) {
            PorterDuffColorFilter filter = new PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN);
            for (Drawable d : tv.getCompoundDrawablesRelative()) {
                if (d != null && !(d instanceof BitmapDrawable)) {
                    d.setColorFilter(filter);
                }
            }
            for (Drawable d : tv.getCompoundDrawables()) {
                if (d != null && !(d instanceof BitmapDrawable)) {
                    d.setColorFilter(filter);
                }
            }
        }

        private void place() {
            if (photo == null) return;
            View lastView = in(header, ACTIONS);
            if (lastView == null || lastView.getHeight() <= 0) lastView = row;
            int[] at = new int[2];
            root.getLocationInWindow(at);
            topAbove = Math.max(0, at[1]);
            float start = content.getY() + (topBarOver() ? topBar.getHeight() : 0f);
            photo.place(topAbove + start, topIn(lastView, appBar) + lastView.getHeight() + PAST_BUTTONS_DP * density);
            updateTopBlurLayout();
        }

        private void ensureTopBlur() {
            int barIndex = root.indexOfChild(topBar);
            if (barIndex <= 0) return;
            if (topBlur == null) {
                topBlur = new EdgeBlurView(root.getContext(), density, true);
                topBlur.setDark(night);
                topBlur.setBackgroundColorBehind(night ? Color.BLACK : Color.WHITE);
                topBlur.setFullFade(true);
                topBlur.setAlpha(0f);
                topBlur.setVisibility(View.INVISIBLE);
                topBlur.setExtent(-1);
                topBlur.setElevation(Math.max(0f, topBar.getElevation() - 0.1f));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(1, computeTopBlurHeight(topAbove, topBar.getHeight(), topBlur.getExtraTop())),
                        Gravity.TOP
                );
                lp.topMargin = -topAbove;
                root.addView(topBlur, barIndex, lp);
                return;
            }
            if (topBlur.getParent() != root) {
                if (topBlur.getParent() instanceof ViewGroup) {
                    ((ViewGroup) topBlur.getParent()).removeView(topBlur);
                }
                root.addView(topBlur, Math.max(0, barIndex));
            } else if (root.indexOfChild(topBlur) != barIndex - 1) {
                root.removeView(topBlur);
                int nextBarIndex = root.indexOfChild(topBar);
                if (nextBarIndex >= 0) {
                    root.addView(topBlur, nextBarIndex);
                }
            }
            updateTopBlurLayout();
        }

        private void updateTopBlurLayout() {
            EdgeBlurView blur = topBlur;
            if (blur == null || !(blur.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
            blur.syncLook();
            blur.setDark(night);
            blur.setBackgroundColorBehind(night ? Color.BLACK : Color.WHITE);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) blur.getLayoutParams();
            int targetHeight = Math.max(1, computeTopBlurHeight(topAbove, topBar.getHeight(), blur.getExtraTop()));
            int targetTopMargin = -topAbove;
            if (lp.height != targetHeight || lp.topMargin != targetTopMargin) {
                lp.height = targetHeight;
                lp.topMargin = targetTopMargin;
                blur.setLayoutParams(lp);
            }
        }

        private boolean topBarOver() {
            return content.getTop() < topBar.getTop() + topBar.getHeight() / 2;
        }

        private void lookForPhoto() {
            try {
                appBar.removeCallbacks(lookAgain);
                if (photo == null || copying || giveUp || !appBar.isAttachedToWindow()) return;
                long now = SystemClock.uptimeMillis();
                if (now - lookedAt < SETTLED_MS - 20L) {
                    if (!tileCaptured) lookLater();
                    return;
                }
                lookedAt = now;
                ImageView tile = firstTile();
                if (lookFrom == 0L || (tile != null && !sawTile)) lookFrom = now;
                sawTile |= tile != null;
                if (tile != null) {
                    sampleTile(tile);
                    return;
                }
                if (tileCaptured) return;
                if (!avatarUsed) {
                    sampleAvatar();
                } else {
                    lookLater();
                }
            } catch (Throwable t) {
                copying = false;
                giveUp = true;
                Logger.printException(() -> "ProfileCover lookForPhoto failed", t);
            }
        }

        private void sampleTile(@NonNull ImageView tile) {
            if (tile.getWidth() <= 0 || tile.getHeight() <= 0) {
                if (!tileCaptured && !avatarUsed) sampleAvatar();
                else if (!tileCaptured) lookLater();
                return;
            }
            copying = true;
            int smallHeight = Math.max(1, Math.round(SMALL * tile.getHeight() / (float) tile.getWidth()));
            ProfileCoverPhoto.copy(tile, SMALL, smallHeight, small -> onTileSampled(tile, small));
        }

        private void sampleAvatar() {
            View avatarView = in(row, AVATAR);
            if (!(avatarView instanceof ImageView) || avatarView.getWidth() <= 0 || avatarView.getHeight() <= 0) {
                lookLater();
                return;
            }
            ImageView avatar = (ImageView) avatarView;
            copying = true;
            int smallHeight = Math.max(1, Math.round(SMALL * avatar.getHeight() / (float) avatar.getWidth()));
            ProfileCoverPhoto.copy(avatar, SMALL, smallHeight, small -> {
                copying = false;
                if (photo == null) return;
                onAvatarSampled(small);
            });
        }

        private void lookLater() {
            if (SystemClock.uptimeMillis() - lookFrom < LOOK_MS) {
                appBar.postDelayed(lookAgain, SETTLED_MS);
            }
        }

        void onTileSampled(@NonNull ImageView tile, @Nullable Bitmap small) {
            if (photo == null) {
                copying = false;
                return;
            }
            if (small == null) {
                copying = false;
                if (!tileCaptured) {
                    recordFailure();
                }
                return;
            }
            int w = small.getWidth();
            int h = small.getHeight();
            int[] pixels = new int[w * h];
            small.getPixels(pixels, 0, w, 0, 0, w, h);
            boolean loaded = !ProfileCoverPhoto.flat(pixels);

            if (tileCaptured) {
                copying = false;
                if (loaded && ProfileCoverPhoto.difference(capturedTileSample, pixels) >= pixels.length) {
                    // Grid refreshed or app bar reused for another account: re-settle and recapture.
                    tileCaptured = false;
                    lastTileSample = pixels;
                    failures = 0;
                    lookFrom = SystemClock.uptimeMillis();
                    lookLater();
                }
                return;
            }

            if (!loaded) {
                copying = false;
                if (!avatarUsed) {
                    sampleAvatar();
                } else {
                    lookLater();
                }
                return;
            }

            boolean same = lastTileSample.length == pixels.length
                    && ProfileCoverPhoto.difference(lastTileSample, pixels) < pixels.length;
            lastTileSample = pixels;
            if (!same) {
                copying = false;
                lookLater();
                return;
            }

            if (tile.getWidth() <= 0 || tile.getHeight() <= 0) {
                copying = false;
                recordFailure();
                return;
            }
            Drawable drawable = tile.getDrawable();
            int wide = Math.max(LARGE, Math.min(LARGEST, drawable == null ? 0 : drawable.getIntrinsicWidth()));
            int tall = Math.max(1, Math.round(wide * tile.getHeight() / (float) tile.getWidth()));
            // Keep copying = true until the large capture finishes; only commit tileCaptured on success.
            ProfileCoverPhoto.copy(tile, wide, tall, large -> onLargeTileCaptured(pixels, large));
        }

        void onLargeTileCaptured(@NonNull int[] samplePixels, @Nullable Bitmap large) {
            copying = false;
            if (photo == null) return;
            if (large == null) {
                recordFailure();
                return;
            }
            failures = 0;
            tileCaptured = true;
            capturedTileSample = samplePixels;
            photo.show(large);
            appBar.invalidate();
        }

        void onAvatarSampled(@Nullable Bitmap small) {
            if (small != null) {
                int w = small.getWidth();
                int h = small.getHeight();
                int[] pixels = new int[w * h];
                small.getPixels(pixels, 0, w, 0, 0, w, h);
                if (!ProfileCoverPhoto.flat(pixels)) {
                    boolean same = lastAvatarSample.length == pixels.length
                            && ProfileCoverPhoto.difference(lastAvatarSample, pixels) < pixels.length;
                    lastAvatarSample = pixels;
                    if (same && !avatarUsed) {
                        avatarUsed = true;
                        int[] soft = pixels.clone();
                        for (int i = 0; i < 3; i++) {
                            ProfileCoverPhoto.blur(soft, w, h, 4);
                        }
                        if (photo != null) {
                            photo.show(Bitmap.createBitmap(soft, w, h, Bitmap.Config.ARGB_8888));
                            appBar.invalidate();
                        }
                    }
                }
            }
            if (!tileCaptured) {
                lookLater();
            }
        }

        private void recordFailure() {
            if (++failures >= MOST_FAILURES) {
                giveUp = true;
            } else {
                lookLater();
            }
        }

        @Nullable
        private ImageView firstTile() {
            View pager = in(root, PAGER);
            if (!(pager instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) pager;
            int scrollX = group.getScrollX();
            int pagerWidth = group.getWidth();
            ImageView clipFallback = null;
            for (int i = 0; i < group.getChildCount(); i++) {
                View list = group.getChildAt(i);
                if (!(list instanceof ViewGroup)
                        || !isCurrentPagerPage(list.getLeft(), list.getWidth(), scrollX, pagerWidth)
                        || list.canScrollVertically(-1)) {
                    continue;
                }
                ImageView tile = findTileIn(list, TILE);
                if (tile != null) return tile;
                if (!tileCaptured && clipFallback == null) {
                    clipFallback = findTileIn(list, CLIP_TILE);
                }
            }
            if (clipFallback != null) return clipFallback;
            // If the active tab isn't the posts grid (or ViewPager offset shifted), still check
            // the posts grid RecyclerView (android:id/list) before settling on the blurred avatar.
            for (int i = 0; i < group.getChildCount(); i++) {
                View list = group.getChildAt(i);
                if (!(list instanceof ViewGroup)
                        || list.getId() != android.R.id.list
                        || list.canScrollVertically(-1)) {
                    continue;
                }
                ImageView tile = findTileIn(list, TILE);
                if (tile != null) return tile;
            }
            return null;
        }

        @Nullable
        private static ImageView findTileIn(@NonNull View container, @NonNull String idName) {
            View tile = in(container, idName);
            return tile instanceof ImageView
                    && tile.getVisibility() == View.VISIBLE
                    && tile.getWidth() > 0
                    && tile.getHeight() > 0
                    ? (ImageView) tile : null;
        }

        void frame() {
            if (!appBar.isAttachedToWindow() || !root.isShown()) return;
            EdgeBlurView blur = topBlur;
            if (blur == null) return;
            boolean over = topBarOver();
            float rest = over ? topBar.getHeight() : 0f;
            float scrolled = rest - appBar.getTop();
            float share = Math.max(0f, Math.min(1f, scrolled / (FROST_DP * density)));
            int vis = share > 0f ? View.VISIBLE : View.INVISIBLE;
            if (blur.getVisibility() != vis) blur.setVisibility(vis);
            if (blur.getAlpha() != share) blur.setAlpha(share);
            if (share > 0f) {
                blur.syncLook();
                View tabs = in(appBar, TABS);
                int tabsTop = tabs != null && tabs.isShown() && tabs.getHeight() > 0
                        ? Math.round(topIn(tabs, root))
                        : Integer.MAX_VALUE;
                int extent = computeTopBlurExtent(topAbove, topBar.getBottom(), blur.getExtraTop(), tabsTop);
                blur.setExtent(extent);
                if (Float.isNaN(lastScrolled) || scrolled != lastScrolled) {
                    lastScrolled = scrolled;
                    blur.invalidate();
                }
            } else {
                lastScrolled = Float.NaN;
            }
        }

        void takeOff() {
            appBar.removeCallbacks(lookAgain);
            List<Runnable> all = new ArrayList<>(undo.values());
            for (int i = all.size() - 1; i >= 0; i--) {
                all.get(i).run();
            }
            undo.clear();
            if (topBlur != null) {
                if (topBlur.getParent() instanceof ViewGroup) {
                    ((ViewGroup) topBlur.getParent()).removeView(topBlur);
                }
                topBlur = null;
            }
            photo = null;
            topAbove = 0;
            lastScrolled = Float.NaN;
            lastTileSample = new int[0];
            capturedTileSample = new int[0];
            lastAvatarSample = new int[0];
            tileCaptured = false;
            copying = false;
            giveUp = false;
            lookFrom = 0L;
            lookedAt = 0L;
            sawTile = false;
            failures = 0;
            avatarUsed = false;
        }
    }

    @Nullable
    private static Object applyIgdsStyle(@NonNull View button, @NonNull String wanted) {
        try {
            Object current = button.getClass().getMethod("getStyle").invoke(button);
            if (!(current instanceof Enum) || ((Enum<?>) current).name().equals(wanted)) return null;
            Object[] constants = ((Enum<?>) current).getDeclaringClass().getEnumConstants();
            if (constants == null) return null;
            for (Object candidate : constants) {
                if (candidate instanceof Enum && ((Enum<?>) candidate).name().equals(wanted)) {
                    setIgdsStyle(button, candidate);
                    return current;
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return null;
    }

    private static void setIgdsStyle(@NonNull View button, @NonNull Object style) {
        try {
            button.getClass().getMethod("setStyle", ((Enum<?>) style).getDeclaringClass()).invoke(button, style);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    static final class AutoSizeState {
        final int type;
        final int min;
        final int max;
        final int step;
        final int[] presets;

        private AutoSizeState(int type, int min, int max, int step, int[] presets) {
            this.type = type;
            this.min = min;
            this.max = max;
            this.step = step;
            this.presets = presets;
        }

        static AutoSizeState capture(@NonNull TextView view) {
            int type = view.getAutoSizeTextType();
            if (type != TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM) {
                return new AutoSizeState(type, -1, -1, -1, null);
            }
            int min = view.getAutoSizeMinTextSize();
            int max = view.getAutoSizeMaxTextSize();
            int step = view.getAutoSizeStepGranularity();
            int[] presets = view.getAutoSizeTextAvailableSizes();
            return new AutoSizeState(type, min, max, step, presets == null ? null : presets.clone());
        }

        void restore(@NonNull TextView view) {
            if (type != TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM) return;
            try {
                if (min > 0 && max > min && step > 0) {
                    view.setAutoSizeTextTypeUniformWithConfiguration(
                            min, max, step, TypedValue.COMPLEX_UNIT_PX);
                } else if (presets != null && presets.length > 0) {
                    view.setAutoSizeTextTypeUniformWithPresetSizes(
                            presets, TypedValue.COMPLEX_UNIT_PX);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static final class Pill extends GradientDrawable {
        final boolean solid;
        final boolean night;

        Pill(boolean solid, boolean night, float density) {
            this.solid = solid;
            this.night = night;
            setCornerRadius(100f * density);
            setColor(pillFillColor(solid, night));
            int stroke = pillStrokeColor(solid, night);
            if (stroke != Color.TRANSPARENT) {
                setStroke(Math.max(1, Math.round(density * 0.75f)), stroke);
            }
        }
    }
}
