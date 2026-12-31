/*
 * Copyright (C) 2026 Meloneko contributors
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.instants;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.Settings;
import app.morphe.extension.instagram.utils.Pref;
import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, manifest = Config.NONE)
public class InstantsIssue27Test {
    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        SharedPref.setBooleanPref(Settings.INSTANTS_ALLOW_SCREENSHOTS.key, false);
        SharedPref.setBooleanPref(Settings.DISABLE_SCREENSHOT_DETECTION.key, false);
        SharedPref.setBooleanPref(Settings.TURN_ON_ALL_GHOST_MODES.key, false);
    }

    @After
    public void tearDown() {
        ReflectionHelpers.setField(ReflectionHelpers.getStaticField(SharedPref.class, "INSTANCE"), "sp", null);
    }

    @Test
    public void headerButtonClearsCloseAndBothRightSideButtonsInLtr() {
        int containerLeft = 0;
        int containerRight = 1080;
        int size = 144;
        int edge = 12;
        int gap = 24;

        int leftMargin = InstantsGalleryHelper.computeHeaderLeftMargin(
                containerLeft, containerRight, 0, size, edge, gap, false
        );
        int closeEnd = containerLeft + edge + size;
        int archiveStartWithCamera = containerRight - edge - size * 2 - gap;

        assertEquals(closeEnd + gap, leftMargin);
        assertTrue(leftMargin >= closeEnd + gap);
        assertTrue(leftMargin + size <= archiveStartWithCamera);
    }

    @Test
    public void headerButtonMirrorsBesideCloseButtonInRtl() {
        int containerLeft = 0;
        int containerRight = 1080;
        int size = 144;
        int edge = 12;
        int gap = 24;

        int leftMargin = InstantsGalleryHelper.computeHeaderLeftMargin(
                containerLeft, containerRight, 0, size, edge, gap, true
        );
        int closeStartRtl = containerRight - edge - size;
        int archiveEndWithCameraRtl = containerLeft + edge + size * 2 + gap;

        assertEquals(closeStartRtl - gap - size, leftMargin);
        assertTrue(leftMargin + size <= closeStartRtl - gap);
        assertTrue(leftMargin >= archiveEndWithCameraRtl);
    }

    @Test
    public void allowInstantsScreenshotsDefaultsOffAndWorksIndependently() {
        assertFalse(Settings.INSTANTS_ALLOW_SCREENSHOTS.defaultValue);
        assertFalse(Pref.allowInstantsScreenshots());

        // Dedicated Instants toggle unlocks Instants screenshots without enabling DM bypass.
        SharedPref.setBooleanPref(Settings.INSTANTS_ALLOW_SCREENSHOTS.key, true);
        assertTrue(Pref.allowInstantsScreenshots());
        assertFalse(Pref.disableScreenshotDetection());

        // Global screenshot detection bypass continues to unlock Instants screenshots.
        SharedPref.setBooleanPref(Settings.INSTANTS_ALLOW_SCREENSHOTS.key, false);
        SharedPref.setBooleanPref(Settings.DISABLE_SCREENSHOT_DETECTION.key, true);
        assertTrue(Pref.allowInstantsScreenshots());
        assertTrue(Pref.disableScreenshotDetection());
    }
}
