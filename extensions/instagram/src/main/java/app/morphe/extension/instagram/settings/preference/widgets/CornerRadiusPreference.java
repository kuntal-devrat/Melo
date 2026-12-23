package app.morphe.extension.instagram.settings.preference.widgets;

import android.content.Context;
import android.graphics.PorterDuff;
import android.preference.Preference;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.patches.feed.rounded.RoundedFrames;
import app.morphe.extension.instagram.settings.StringSetting;

/**
 * Inline slider (0–48 dp) for tuning rounded corner intensity on Posts, Stories, or Reels.
 */
public final class CornerRadiusPreference extends Preference {
    private final StringSetting setting;
    private final Runnable onChanged;
    private TextView titleView;
    private TextView valueView;
    private SeekBar seekBar;
    private boolean dragging;

    public CornerRadiusPreference(Context context, String title, StringSetting setting, Runnable onChanged) {
        super(context);
        this.setting = setting;
        this.onChanged = onChanged;
        setKey(setting.key);
        setTitle(title);
        setPersistent(false);
        setSelectable(false);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(
                InstagramPreferenceStyle.dp(context, 32),
                InstagramPreferenceStyle.dp(context, 12),
                InstagramPreferenceStyle.dp(context, 32),
                InstagramPreferenceStyle.dp(context, 14)
        );
        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        header.addView(titleView, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
        ));

        valueView = new TextView(context);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        header.addView(valueView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        seekBar = new SeekBar(context);
        seekBar.setMax(RoundedFrames.MAX_RADIUS_DP);
        seekBar.setPadding(
                seekBar.getPaddingLeft(),
                InstagramPreferenceStyle.dp(context, 10),
                seekBar.getPaddingRight(),
                0
        );
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                showValue(progress);
                if (!dragging) save(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                int progress = bar.getProgress();
                save(progress);
                showValue(progress);
            }
        });
        row.addView(seekBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        return row;
    }

    private void save(int dp) {
        SharedPref.setStringPref(setting.key, Integer.toString(dp));
        if (onChanged != null) onChanged.run();
    }

    private void showValue(int dp) {
        if (valueView != null) valueView.setText(dp + " dp");
    }

    private int currentDp() {
        return Math.round(RoundedFrames.radiusDp(setting));
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);

        InstagramPreferenceStyle.applyCardBackground(this, view);
        boolean enabled = isEnabled();
        int titleColor = enabled
                ? InstagramPreferenceStyle.primaryTextColor()
                : InstagramPreferenceStyle.disabledTextColor();
        int valueColor = enabled
                ? InstagramPreferenceStyle.selectionColor()
                : InstagramPreferenceStyle.disabledTextColor();

        if (titleView != null) {
            titleView.setText(getTitle());
            titleView.setTextColor(titleColor);
        }
        if (valueView != null) {
            valueView.setTextColor(valueColor);
        }
        if (seekBar != null) {
            int dp = currentDp();
            seekBar.setEnabled(enabled);
            seekBar.setProgress(dp);
            seekBar.getProgressDrawable().setColorFilter(valueColor, PorterDuff.Mode.SRC_IN);
            if (seekBar.getThumb() != null) {
                seekBar.getThumb().setColorFilter(valueColor, PorterDuff.Mode.SRC_IN);
            }
            showValue(dp);
        }
        view.setEnabled(enabled);
    }
}
