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
import android.graphics.RectF;
import android.view.View;
import android.view.ViewTreeObserver;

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
