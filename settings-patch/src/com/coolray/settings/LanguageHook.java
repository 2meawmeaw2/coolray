package com.coolray.settings;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.os.LocaleList;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Checkable;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.flyme.auto.design.widget.FlymeTextView;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Adds a "Language" section to the Display page of Flyme Settings (IHU624G has no language page).
 *
 * Called from one smali line in DisplayFragment.onViewCreated (see patch.py), right after the
 * stock super call. The section is built from Settings' own resources, so it looks native:
 *   title   - a FlymeTextView in style TitleTextView.gray, like "Display mode" and "Brightness"
 *   buttons - stock layout include_live_drive_mode (a FlymeButtonToggleGroup of FlymeButton.Group
 *             buttons, the same control as the page's Units selector), cut down to three
 * It sits directly under the Display mode group, so the stock Brightness title keeps its own top
 * gap and the page spacing stays right whichever optional sections this car shows.
 *
 * Settings runs as android.uid.system, so it holds CHANGE_CONFIGURATION and may call
 * LocalePicker.updateLocales, which persists the choice (persist.sys.locale). The change recreates
 * SettingsActivity, which rebuilds this section with the new language ticked.
 * Every entry point catches Throwable: a failure here must never take Settings down.
 */
public final class LanguageHook {
    private static final String TAG = "CoolrayLang";
    private static final String MARKER = "coolray_language_section";

    // Resource ids of the factory Settings build this patch targets (build.sh checks its sha256).
    static final int ID_DISPLAY_MODE = 0x7f090156;       // id/display_mode, the Auto/Dark/Light group
    static final int LAYOUT_TOGGLE = 0x7f0c00a2;         // layout/include_live_drive_mode, 5 buttons
    static final int STYLE_SECTION_TITLE = 0x7f1202b3;   // style/TitleTextView.gray
    static final int DIMEN_SECTION_GAP = 0x7f071da2;     // dimen/x_88, gap above "Brightness"
    static final int DIMEN_TITLE_GAP = 0x7f071884;       // dimen/x_24, section title -> its control

    static final String[] TAGS = {"en-GB", "fr-FR", "ar-DZ"};
    static final String[] NAMES = {"English", "Français", "العربية"};

    private LanguageHook() {}

    public static void attach(View page) {
        try {
            addSection(page);
        } catch (Throwable t) {
            Log.w(TAG, "language section not added, Display page left stock", t);
        }
    }

    private static void addSection(View page) {
        View anchor = page.findViewById(ID_DISPLAY_MODE);
        if (anchor == null || !(anchor.getParent() instanceof LinearLayout)) {
            Log.w(TAG, "display_mode group not found, Display page left stock");
            return;
        }
        LinearLayout column = (LinearLayout) anchor.getParent();
        if (column.findViewWithTag(MARKER) != null) return;
        Context c = page.getContext();
        Resources res = c.getResources();

        ViewGroup group = (ViewGroup) LayoutInflater.from(c).inflate(LAYOUT_TOGGLE, column, false);
        if (group.getChildCount() < TAGS.length) {
            Log.w(TAG, "toggle layout has " + group.getChildCount() + " buttons, Display page left stock");
            return;
        }
        while (group.getChildCount() > TAGS.length) group.removeViewAt(group.getChildCount() - 1);
        group.setId(View.generateViewId());
        group.setTag(null);
        for (int i = 0; i < TAGS.length; i++) {
            final int index = i;
            View b = group.getChildAt(i);
            // The stock ids also live on the Quick page's drive-mode buttons: never share them.
            b.setId(View.generateViewId());
            b.setTag(null);
            b.setSaveEnabled(false);
            ((TextView) b).setText(NAMES[i]);
            // The stock contentDescriptions are voice-assistant command data: never keep them.
            b.setContentDescription(NAMES[i]);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pick(v, index);
                }
            });
        }
        int current = currentIndex(c);
        if (current >= 0) ((Checkable) group.getChildAt(current)).setChecked(true);
        ((ViewGroup.MarginLayoutParams) group.getLayoutParams()).topMargin =
                res.getDimensionPixelSize(DIMEN_TITLE_GAP);

        TextView title = new FlymeTextView(c);
        title.setTextAppearance(STYLE_SECTION_TITLE);
        // FlymeTextView applies the appearance's lineHeight only when inflated; do the same here.
        TypedArray a = c.obtainStyledAttributes(STYLE_SECTION_TITLE, new int[] {android.R.attr.lineHeight});
        int lineHeight = a.getDimensionPixelSize(0, 0);
        a.recycle();
        if (lineHeight > title.getLineHeight()) title.setLineHeight(lineHeight);
        if (lineHeight > title.getMinHeight()) title.setMinHeight(lineHeight);
        title.setText(text(c, "Language", "Langue", "اللغة"));
        title.setTag(MARKER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = res.getDimensionPixelSize(DIMEN_SECTION_GAP);

        int at = column.indexOfChild(anchor) + 1;
        column.addView(title, at, lp);
        column.addView(group, at + 1);
    }

    /** The toggle group has already moved its tick to the tapped button. */
    private static void pick(View v, int index) {
        try {
            Context c = v.getContext();
            int current = currentIndex(c);
            if (index == current) return;
            if (!isParked(c)) {
                if (current >= 0) ((Checkable) ((ViewGroup) v.getParent()).getChildAt(current)).setChecked(true);
                Toast.makeText(c, text(c, "Please use this function in P gear",
                        "Veuillez utiliser cette fonction en position P",
                        "يرجى استخدام هذه الوظيفة في وضع P"), Toast.LENGTH_SHORT).show();
                return;
            }
            if (!apply(TAGS[index]) && current >= 0) {
                ((Checkable) ((ViewGroup) v.getParent()).getChildAt(current)).setChecked(true);
            }
        } catch (Throwable t) {
            Log.e(TAG, "language pick failed", t);
        }
    }

    static boolean apply(String tag) {
        try {
            Class<?> picker = Class.forName("com.android.internal.app.LocalePicker");
            Method update = picker.getMethod("updateLocales", LocaleList.class);
            Log.i(TAG, "switching system locale to " + tag);
            update.invoke(null, LocaleList.forLanguageTags(tag));
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "updateLocales(" + tag + ") failed", t);
            return false;
        }
    }

    /** SettingsActivity.isParking(): the same parking state its own park-only items use. */
    private static boolean isParked(Context c) {
        try {
            Activity a = activityOf(c);
            Method m = a.getClass().getMethod("isParking");
            return (Boolean) m.invoke(a);
        } catch (Throwable t) {
            Log.w(TAG, "isParking unavailable, allowing", t);
            return true;
        }
    }

    private static Activity activityOf(Context c) {
        while (!(c instanceof Activity) && c instanceof ContextWrapper) c = ((ContextWrapper) c).getBaseContext();
        return (Activity) c;
    }

    private static int currentIndex(Context c) {
        String lang = c.getResources().getConfiguration().getLocales().get(0).getLanguage();
        for (int i = 0; i < TAGS.length; i++) {
            if (Locale.forLanguageTag(TAGS[i]).getLanguage().equals(lang)) return i;
        }
        return -1;
    }

    private static String text(Context c, String en, String fr, String ar) {
        int i = currentIndex(c);
        return i == 1 ? fr : i == 2 ? ar : en;
    }
}
