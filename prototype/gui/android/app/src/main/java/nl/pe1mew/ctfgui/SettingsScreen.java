package nl.pe1mew.ctfgui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Settings are about the app and not part of the game (G68). So this screen has nothing of the look of the game: it uses
 * the font, checkboxes, pull-downs and dialogs of the phone itself.
 */
final class SettingsScreen {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** Also for the dialogs that belong to this screen. */
    final Context context;
    final LinearLayout view;
    final int background;
    private final LinearLayout list;
    private final int text, quiet, line, accent;
    private final float density;

    SettingsScreen(Activity activity, boolean dark, String title, String backLabel, Runnable back) {
        // The app can be dark while the phone is light, and the other way around.
        ContextThemeWrapper themed = new ContextThemeWrapper(activity,
                dark ? android.R.style.Theme_DeviceDefault : android.R.style.Theme_DeviceDefault_Light);
        Configuration configuration = new Configuration();
        configuration.uiMode = dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        themed.applyOverrideConfiguration(configuration);
        context = themed;
        density = activity.getResources().getDisplayMetrics().density;
        background = Color.parseColor(dark ? "#121212" : "#FFFFFF");
        text = Color.parseColor(dark ? "#C8C8C8" : "#1B1B1B");
        quiet = Color.parseColor(dark ? "#9A9A9A" : "#5F6368");
        line = Color.parseColor(dark ? "#2C2C2C" : "#E3E5E8");
        TypedArray colours = context.obtainStyledAttributes(new int[]{android.R.attr.colorAccent});
        accent = colours.getColor(0, text);
        colours.recycle();

        view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setBackgroundColor(background);
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        ImageView arrow = icon(R.drawable.ic_back, text);
        arrow.setPadding(dp(16), dp(16), dp(16), dp(16));
        arrow.setContentDescription(backLabel);
        arrow.setBackground(pressed(true));
        arrow.setOnClickListener(clicked -> back.run());
        bar.addView(arrow, new LinearLayout.LayoutParams(dp(56), dp(56)));
        TextView heading = label(title, 20, text);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setPadding(dp(8), 0, 0, 0);
        bar.addView(heading);
        view.addView(bar, new LinearLayout.LayoutParams(MATCH, dp(60)));
        ScrollView scroll = new ScrollView(context);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, dp(24));
        scroll.addView(list);
        view.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
    }

    void section(String name) {
        if (list.getChildCount() > 0) {
            View divider = new View(context);
            divider.setBackgroundColor(line);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1)));
            params.topMargin = dp(8);
            list.addView(divider, params);
        }
        TextView heading = label(name, 14, accent);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setPadding(dp(24), dp(16), dp(24), dp(4));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            heading.setAccessibilityHeading(true);
        }
        list.addView(heading);
    }

    void pullDown(String name, String[] options, int selected, IntConsumer chosen) {
        Spinner spinner = new Spinner(context, Spinner.MODE_DROPDOWN);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item, options) {
            @Override
            public View getView(int position, View old, ViewGroup parent) {
                TextView chosen = (TextView) super.getView(position, old, parent);
                chosen.setTextSize(16);
                chosen.setTextColor(quiet);
                return chosen;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected, false);
        spinner.setContentDescription(name);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            private int now = selected;

            @Override
            public void onItemSelected(AdapterView<?> parent, View item, int position, long id) {
                if (position != now) {  // it is also called once at the start
                    now = position;
                    chosen.accept(position);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        row(name, "", spinner, spinner::performClick);
    }

    void checkBox(String name, String summary, boolean on, Consumer<Boolean> changed) {
        // Not the one of the phone: Samsung draws it round, like a choice between options.
        CheckBox box = new CheckBox(new ContextThemeWrapper(context, android.R.style.Theme_Material_Light));
        box.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{accent, quiet}));
        box.setChecked(on);
        box.setContentDescription(name);
        box.setOnCheckedChangeListener((view, checked) -> changed.accept(checked));
        row(name, summary, box, box::toggle);
    }

    void item(String name, String summary, Runnable action) {
        row(name, summary, null, action);
    }

    /** Opens something outside the app, and the icon says so before you tap it. */
    void outside(String name, String summary, Runnable action) {
        ImageView icon = icon(R.drawable.ic_outside, quiet);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
        row(name, summary, icon, action);
    }

    private void row(String name, String summary, View end, Runnable action) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(24), dp(8), dp(24), dp(8));
        row.setBackground(pressed(false));
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(label(name, 17, text));
        if (!summary.isEmpty()) {
            words.addView(label(summary, 14, quiet));
        }
        words.setPadding(0, 0, dp(16), 0);
        row.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (end != null) {
            row.addView(end);
        }
        row.setOnClickListener(view -> action.run());
        list.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private TextView label(String words, int size, int colour) {
        TextView label = new TextView(context);
        label.setText(words);
        label.setTextSize(size);
        label.setTextColor(colour);
        return label;
    }

    private ImageView icon(int id, int colour) {
        ImageView icon = new ImageView(context);
        icon.setImageDrawable(context.getDrawable(id).mutate());
        icon.setColorFilter(colour);
        return icon;
    }

    private android.graphics.drawable.Drawable pressed(boolean round) {
        TypedArray found = context.obtainStyledAttributes(new int[]{round
                ? android.R.attr.selectableItemBackgroundBorderless : android.R.attr.selectableItemBackground});
        android.graphics.drawable.Drawable drawable = found.getDrawable(0);
        found.recycle();
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * density);
    }
}
