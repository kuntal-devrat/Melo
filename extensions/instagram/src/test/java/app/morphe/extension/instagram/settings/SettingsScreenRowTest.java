/*
 * Copyright (C) 2026 Meloneko contributors
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, manifest = Config.NONE)
public class SettingsScreenRowTest {
    private enum FakeScreenId {
        MAIN_SETTINGS_SCREEN,
        ACCOUNT_PRIVACY
    }

    public static final class FakeFragment {
        private final Bundle args;

        FakeFragment(Bundle args) {
            this.args = args;
        }

        public Bundle getArguments() {
            return args;
        }
    }

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        SharedPref.setBooleanPref(Settings.SHOW_SETTINGS_SCREEN_ROW.key, false);
        SharedPref.setBooleanPref(Settings.HIDE_SETTINGS_FROM_PROFILE.key, false);
    }

    @After
    public void tearDown() {
        ReflectionHelpers.setStaticField(SettingsScreenRow.class, "hooked", false);
        ReflectionHelpers.setField(ReflectionHelpers.getStaticField(SharedPref.class, "INSTANCE"), "sp", null);
    }

    @Test
    public void matchesOnlyMainSettingsScreen() {
        assertFalse(SettingsScreenRow.isMainScreen(null));
        assertFalse(SettingsScreenRow.isMainScreen(new Bundle()));

        Bundle other = new Bundle();
        other.putSerializable(SettingsScreenRow.SCREEN_ID, FakeScreenId.ACCOUNT_PRIVACY);
        assertFalse(SettingsScreenRow.isMainScreen(other));

        Bundle main = new Bundle();
        main.putSerializable(SettingsScreenRow.SCREEN_ID, FakeScreenId.MAIN_SETTINGS_SCREEN);
        assertTrue(SettingsScreenRow.isMainScreen(main));
    }

    @Test
    public void wrapsMainScreenOnlyWhenToggleEnabled() {
        Bundle main = new Bundle();
        main.putSerializable(SettingsScreenRow.SCREEN_ID, FakeScreenId.MAIN_SETTINGS_SCREEN);
        FakeFragment fragment = new FakeFragment(main);
        View composeView = new View(context);

        SharedPref.setBooleanPref(Settings.SHOW_SETTINGS_SCREEN_ROW.key, false);
        SettingsScreenRow.creating(fragment);
        assertSame(composeView, SettingsScreenRow.withRow(composeView));

        SharedPref.setBooleanPref(Settings.SHOW_SETTINGS_SCREEN_ROW.key, true);
        SettingsScreenRow.creating(fragment);
        View wrapped = SettingsScreenRow.withRow(composeView);
        assertNotSame(composeView, wrapped);
        assertTrue(wrapped instanceof LinearLayout);
        LinearLayout column = (LinearLayout) wrapped;
        assertEquals(3, column.getChildCount());
        assertNotNull(column.findViewWithTag(SettingsScreenRow.TAG));
        assertSame(composeView, column.getChildAt(2));
    }

    @Test
    public void coexistsWithHushGramAndAvoidsDuplicateRows() {
        LinearLayout existing = new LinearLayout(context);
        existing.setOrientation(LinearLayout.VERTICAL);
        View hushRow = new View(context);
        hushRow.setTag(SettingsScreenRow.HUSHGRAM_TAG);
        View divider = new View(context);
        View composeView = new View(context);
        existing.addView(hushRow);
        existing.addView(divider);
        existing.addView(composeView);

        View first = SettingsScreenRow.addRow(existing);
        assertSame(existing, first);
        assertEquals(5, existing.getChildCount());
        assertEquals(SettingsScreenRow.TAG, existing.getChildAt(2).getTag());

        View second = SettingsScreenRow.addRow(existing);
        assertSame(existing, second);
        assertEquals(5, existing.getChildCount());
    }

    @Test
    public void bothTogglesDefaultToOffAndAreIndependent() {
        assertFalse(Settings.SHOW_SETTINGS_SCREEN_ROW.defaultValue);
        assertFalse(Settings.HIDE_SETTINGS_FROM_PROFILE.defaultValue);

        assertFalse(SettingsScreenRow.isRowActive());
        assertFalse(SettingsScreenRow.isHiddenOnProfile());

        SettingsScreenRow.markHooked();
        SharedPref.setBooleanPref(Settings.SHOW_SETTINGS_SCREEN_ROW.key, true);
        assertTrue(SettingsScreenRow.isRowActive());
        assertFalse(SettingsScreenRow.isHiddenOnProfile());

        SharedPref.setBooleanPref(Settings.SHOW_SETTINGS_SCREEN_ROW.key, false);
        SharedPref.setBooleanPref(Settings.HIDE_SETTINGS_FROM_PROFILE.key, true);
        assertFalse(SettingsScreenRow.isRowActive());
        assertTrue(SettingsScreenRow.isHiddenOnProfile());

        // Hook miss must restore profile access even if HIDE_SETTINGS_FROM_PROFILE is saved ON.
        ReflectionHelpers.setStaticField(SettingsScreenRow.class, "hooked", false);
        assertFalse(SettingsScreenRow.isHiddenOnProfile());
    }

    @Test
    public void appearanceSectionRemainsAvailableWhenSettingsRowHooked() {
        assertFalse(SettingsStatus.appearanceSection(context));
        SettingsScreenRow.markHooked();
        assertTrue(SettingsStatus.appearanceSection(context));
    }
}
