/*
 * Copyright (C) 2026 Meloneko contributors
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.userprofile;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.Settings;
import app.morphe.extension.instagram.settings.SettingsStatus;
import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, manifest = Config.NONE)
public class ProfileCoverTest {
    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        SharedPref.setBooleanPref(Settings.PROFILE_COVER_PHOTO.key, false);
        SettingsStatus.profileCover = false;
        SettingsStatus.followBackIndicator = false;
        SettingsStatus.followListNonFollowerBadge = false;
    }

    @After
    public void tearDown() {
        SettingsStatus.profileCover = false;
        ReflectionHelpers.setField(ReflectionHelpers.getStaticField(SharedPref.class, "INSTANCE"), "sp", null);
    }

    @Test
    public void settingDefaultsOffAndEnablesProfileSection() {
        assertFalse(Settings.PROFILE_COVER_PHOTO.defaultValue);
        assertFalse(ProfileCover.isEnabled());
        assertFalse(SettingsStatus.profileSection());

        SettingsStatus.profileCover();
        assertTrue(SettingsStatus.profileCover);
        assertTrue(SettingsStatus.profileSection());

        SharedPref.setBooleanPref(Settings.PROFILE_COVER_PHOTO.key, true);
        assertTrue(ProfileCover.isEnabled());
    }

    @Test
    public void countsShrinkOnlyAsFarAsReadable() {
        assertEquals(40f, ProfileCover.fits(40f, 30f, 500f, 600f), 0.001f);
        assertEquals(32f, ProfileCover.fits(40f, 30f, 500f, 400f), 0.001f);
        assertEquals(30f, ProfileCover.fits(40f, 30f, 5000f, 400f), 0.001f);
        assertEquals(40f, ProfileCover.fits(40f, 30f, 0f, 400f), 0.001f);
        assertEquals(40f, ProfileCover.fits(40f, 30f, 500f, 0f), 0.001f);
    }

    @Test
    public void coverFillsTargetAndCentersImage() {
        assertArrayEquals(
                new float[]{2f, 0f, -50f, 0f, 2f, 0f, 0f, 0f, 1f},
                ProfileCoverPhoto.fill(100, 100, new RectF(0f, 0f, 100f, 200f)),
                0.001f
        );
        // Zero dimensions return identity matrix safely.
        assertArrayEquals(
                new float[]{1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f},
                ProfileCoverPhoto.fill(0, 100, new RectF(0f, 0f, 100f, 200f)),
                0.001f
        );
    }

    @Test
    public void flatDetectsPlaceholderAndHandlesEmptyArrays() {
        assertTrue(ProfileCoverPhoto.flat(null));
        assertTrue(ProfileCoverPhoto.flat(new int[0]));
        assertTrue(ProfileCoverPhoto.flat(new int[]{0xFF121417, 0xFF131518, 0xFF121417}));
        assertFalse(ProfileCoverPhoto.flat(new int[]{0xFF121417, 0xFF806040, 0xFF121417}));
    }

    @Test
    public void differenceAndBlurGuardInvalidInputs() {
        assertEquals(Integer.MAX_VALUE, ProfileCoverPhoto.difference(null, new int[]{0}));
        assertEquals(Integer.MAX_VALUE, ProfileCoverPhoto.difference(new int[]{0}, new int[]{0, 1}));
        assertEquals(0, ProfileCoverPhoto.difference(new int[]{0xFF112233}, new int[]{0xFF112233}));
        assertEquals(30, ProfileCoverPhoto.difference(new int[]{0xFF102030}, new int[]{0xFF1A2A3A}));

        ProfileCoverPhoto.blur(null, 2, 2, 1);
        ProfileCoverPhoto.blur(new int[]{0xFF000000}, 2, 2, 1);
        int[] pixels = {
                0xFFFFFFFF, 0xFF000000,
                0xFF000000, 0xFF000000
        };
        ProfileCoverPhoto.blur(pixels, 2, 2, 1);
        // After blurring a single white corner into a 2x2 grid, every pixel gains brightness.
        for (int pixel : pixels) {
            assertTrue((pixel & 0xFF) > 0);
        }
    }

    @Test
    public void screenShapeChangesWithNightModeAndDimensions() {
        Configuration base = new Configuration();
        base.screenWidthDp = 412;
        base.screenHeightDp = 915;
        base.densityDpi = 420;
        base.fontScale = 1.0f;
        base.uiMode = Configuration.UI_MODE_NIGHT_NO;

        Configuration night = new Configuration(base);
        night.uiMode = Configuration.UI_MODE_NIGHT_YES;
        assertNotEquals(ProfileCover.screenShape(base), ProfileCover.screenShape(night));

        Configuration rotated = new Configuration(base);
        rotated.screenWidthDp = 915;
        rotated.screenHeightDp = 412;
        assertNotEquals(ProfileCover.screenShape(base), ProfileCover.screenShape(rotated));
    }

    @Test
    public void watcherNeverRegistersPreDrawListenerTwice() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        View decor = activity.getWindow().getDecorView();
        ProfileCover.Watcher watcher = new ProfileCover.Watcher(activity, decor);

        watcher.install();
        watcher.install();
        watcher.onViewAttachedToWindow(decor);

        assertTrue(watcher.isPreDrawAdded());
        assertTrue(watcher.isGlobalLayoutAdded());

        ViewTreeObserver observer = decor.getViewTreeObserver();
        int count = countListener(observer, "mOnPreDrawListeners", watcher);
        assertEquals(1, count);

        watcher.uninstall();
        assertFalse(watcher.isPreDrawAdded());
        assertFalse(watcher.isGlobalLayoutAdded());
        assertEquals(0, countListener(observer, "mOnPreDrawListeners", watcher));
    }

    @Test
    public void autoSizeStateRestoresUniformRangeAndPresetSizes() {
        Context context = RuntimeEnvironment.getApplication();

        TextView rangeView = new TextView(context);
        rangeView.setAutoSizeTextTypeUniformWithConfiguration(10, 20, 2, TypedValue.COMPLEX_UNIT_PX);
        ProfileCover.AutoSizeState rangeState = ProfileCover.AutoSizeState.capture(rangeView);
        rangeView.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_NONE, rangeView.getAutoSizeTextType());
        rangeState.restore(rangeView);
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, rangeView.getAutoSizeTextType());
        assertEquals(10, rangeView.getAutoSizeMinTextSize());
        assertEquals(20, rangeView.getAutoSizeMaxTextSize());
        assertEquals(2, rangeView.getAutoSizeStepGranularity());

        TextView presetView = new TextView(context);
        int[] presets = {12, 16, 22};
        presetView.setAutoSizeTextTypeUniformWithPresetSizes(presets, TypedValue.COMPLEX_UNIT_PX);
        ProfileCover.AutoSizeState presetState = ProfileCover.AutoSizeState.capture(presetView);
        presetView.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        presetState.restore(presetView);
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, presetView.getAutoSizeTextType());
        assertArrayEquals(presets, presetView.getAutoSizeTextAvailableSizes());
    }

    @Test
    public void detachedPageIsRemovedFromPagesMapDuringPreDraw() throws Exception {
        SharedPref.setBooleanPref(Settings.PROFILE_COVER_PHOTO.key, true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();

        int appBarId = View.generateViewId();
        int headerId = View.generateViewId();
        int rowId = View.generateViewId();
        int topBarId = View.generateViewId();
        @SuppressWarnings("unchecked")
        Map<String, Integer> idCache = (Map<String, Integer>) ReflectionHelpers.getStaticField(ProfileCover.class, "ID_CACHE");
        idCache.put(ProfileCover.APP_BAR, appBarId);
        idCache.put(ProfileCover.HEADER, headerId);
        idCache.put(ProfileCover.HEADER_ROW, rowId);
        idCache.put(ProfileCover.TOP_BAR, topBarId);

        FrameLayout root = new FrameLayout(activity);
        FrameLayout appBar = new FrameLayout(activity);
        appBar.setId(appBarId);
        FrameLayout header = new FrameLayout(activity);
        header.setId(headerId);
        LinearLayout row = new LinearLayout(activity);
        row.setId(rowId);
        header.addView(row);
        appBar.addView(header);
        View topBar = new View(activity);
        topBar.setId(topBarId);
        root.addView(appBar);
        root.addView(topBar);
        decor.addView(root);

        ProfileCover.Page page = ProfileCover.Page.of(activity, appBar);
        @SuppressWarnings("unchecked")
        Map<View, ProfileCover.Page> pages = (Map<View, ProfileCover.Page>) ReflectionHelpers.getStaticField(ProfileCover.class, "PAGES");
        pages.put(appBar, page);

        decor.removeView(root);
        assertFalse(appBar.isAttachedToWindow());

        ProfileCover.Watcher watcher = new ProfileCover.Watcher(activity, decor);
        watcher.onPreDraw();
        assertFalse(pages.containsKey(appBar));
        idCache.clear();
        pages.clear();
    }

    @Test
    public void countsUndoRestoresOriginalRightPadding() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        FrameLayout appBar = new FrameLayout(activity);
        FrameLayout header = new FrameLayout(activity);
        LinearLayout row = new LinearLayout(activity);
        row.layout(0, 0, 1080, 300);

        int headerId = View.generateViewId();
        int rowId = View.generateViewId();
        int topBarId = View.generateViewId();
        int countsId = View.generateViewId();
        header.setId(headerId);
        row.setId(rowId);
        View topBar = new View(activity);
        topBar.setId(topBarId);
        LinearLayout counts = new LinearLayout(activity);
        counts.setId(countsId);
        counts.layout(200, 0, 1000, 100);
        LinearLayout pair = new LinearLayout(activity);
        pair.setOrientation(LinearLayout.VERTICAL);
        TextView value = new TextView(activity);
        value.setText("123");
        value.setPadding(4, 1, 14, 2);
        value.setAutoSizeTextTypeUniformWithConfiguration(10, 18, 2, TypedValue.COMPLEX_UNIT_PX);
        TextView word = new TextView(activity);
        word.setText("posts");
        word.setPadding(6, 1, 18, 2);
        pair.addView(value, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        pair.addView(word, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        counts.addView(pair, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(counts);
        header.addView(row);
        appBar.addView(header);
        root.addView(appBar);
        root.addView(topBar);

        @SuppressWarnings("unchecked")
        Map<String, Integer> idCache = (Map<String, Integer>) ReflectionHelpers.getStaticField(ProfileCover.class, "ID_CACHE");
        idCache.put(ProfileCover.HEADER, headerId);
        idCache.put(ProfileCover.HEADER_ROW, rowId);
        idCache.put(ProfileCover.TOP_BAR, topBarId);
        idCache.put(ProfileCover.COUNTS, countsId);

        ProfileCover.Page page = ProfileCover.Page.of(activity, appBar);
        assertTrue(ReflectionHelpers.callInstanceMethod(page, "counts"));
        assertEquals(0, value.getPaddingRight());
        assertEquals(0, word.getPaddingRight());
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_NONE, value.getAutoSizeTextType());

        page.takeOff();
        assertEquals(4, value.getPaddingLeft());
        assertEquals(14, value.getPaddingRight());
        assertEquals(6, word.getPaddingLeft());
        assertEquals(18, word.getPaddingRight());
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, value.getAutoSizeTextType());
        idCache.clear();
    }

    @Test
    public void largeCaptureRetriesAndRecapturesWhenTileChanges() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        FrameLayout appBar = new FrameLayout(activity);
        FrameLayout header = new FrameLayout(activity);
        LinearLayout row = new LinearLayout(activity);
        int headerId = View.generateViewId();
        int rowId = View.generateViewId();
        int topBarId = View.generateViewId();
        header.setId(headerId);
        row.setId(rowId);
        View topBar = new View(activity);
        topBar.setId(topBarId);
        header.addView(row);
        appBar.addView(header);
        root.addView(appBar);
        root.addView(topBar);

        @SuppressWarnings("unchecked")
        Map<String, Integer> idCache = (Map<String, Integer>) ReflectionHelpers.getStaticField(ProfileCover.class, "ID_CACHE");
        idCache.put(ProfileCover.HEADER, headerId);
        idCache.put(ProfileCover.HEADER_ROW, rowId);
        idCache.put(ProfileCover.TOP_BAR, topBarId);

        ProfileCover.Page page = ProfileCover.Page.of(activity, appBar);
        ReflectionHelpers.setField(page, "photo", new ProfileCoverPhoto(true));

        // Null large capture must NOT commit tileCaptured and must allow retries up to MOST_FAILURES.
        int[] sampleA = {0xFF101010, 0xFFF0F0F0};
        page.copying = true;
        page.onLargeTileCaptured(sampleA, null);
        assertFalse(page.copying);
        assertFalse(page.tileCaptured);
        assertEquals(1, page.failures);
        assertFalse(page.giveUp);

        // Successful large capture commits tileCaptured and retains the sample.
        Bitmap large = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
        page.onLargeTileCaptured(sampleA, large);
        assertTrue(page.tileCaptured);
        assertEquals(0, page.failures);
        assertArrayEquals(sampleA, page.capturedTileSample);

        // A changed non-flat tile invalidates tileCaptured so the next poll settles and recaptures.
        Bitmap tileB = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
        tileB.setPixel(0, 0, 0xFF00FF00);
        tileB.setPixel(1, 0, 0xFFFF0000);
        ImageView tileView = new ImageView(activity);
        page.onTileSampled(tileView, tileB);
        assertFalse(page.tileCaptured);
        assertFalse(page.copying);
        idCache.clear();
    }

    @Test
    public void topFrostSamplesDirectlyWhenOverContentAndRefreshesFasterOnScroll() {
        RectF whole = new RectF(0f, -100f, 1080f, 150f);

        RectF direct = ProfileTopFrost.sampleRect(true, whole);
        assertEquals(whole.left, direct.left, 0.001f);
        assertEquals(whole.top, direct.top, 0.001f);
        assertEquals(whole.right, direct.right, 0.001f);
        assertEquals(whole.bottom, direct.bottom, 0.001f);

        RectF ambient = ProfileTopFrost.sampleRect(false, whole);
        assertEquals(whole.bottom, ambient.top, 0.001f);
        assertEquals(whole.bottom + whole.height(), ambient.bottom, 0.001f);

        assertTrue(ProfileTopFrost.shouldRefresh(false, true, false, 0L));
        assertTrue(ProfileTopFrost.shouldRefresh(true, false, false, 0L));
        assertFalse(ProfileTopFrost.shouldRefresh(true, true, true, 16L));
        assertTrue(ProfileTopFrost.shouldRefresh(true, true, true, 32L));
        assertFalse(ProfileTopFrost.shouldRefresh(true, true, false, 100L));
        assertTrue(ProfileTopFrost.shouldRefresh(true, true, false, 180L));
    }

    private static int countListener(ViewTreeObserver observer, String fieldName, Object target) throws Exception {
        Field field = ViewTreeObserver.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object listObj = field.get(observer);
        if (listObj == null) return 0;
        // Robolectric / Android wraps listeners in CopyOnWriteArray.
        try {
            Field dataField = listObj.getClass().getDeclaredField("mData");
            dataField.setAccessible(true);
            Object data = dataField.get(listObj);
            if (data instanceof List<?>) {
                int matches = 0;
                for (Object item : (List<?>) data) {
                    if (item == target) matches++;
                }
                return matches;
            }
        } catch (NoSuchFieldException ignored) {
        }
        if (listObj instanceof List<?>) {
            int matches = 0;
            for (Object item : (List<?>) listObj) {
                if (item == target) matches++;
            }
            return matches;
        }
        return 0;
    }
}
