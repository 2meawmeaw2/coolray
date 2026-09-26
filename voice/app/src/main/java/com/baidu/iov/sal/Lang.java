package com.baidu.iov.sal;

import android.content.Context;

import java.io.File;
import java.util.Locale;

/** System language -> lexicon and speech model. The Settings -> Display switch sets the locale. */
final class Lang {
    private Lang() {}

    /** Lexicon name: Arabic means Algiers Darija here. */
    static String current() {
        String l = Locale.getDefault().getLanguage();
        if ("ar".equals(l)) return "ar-DZ";
        if ("fr".equals(l)) return "fr";
        return "en";
    }

    /** Pushed by voice/app/push-models.sh; kept out of the APK so updates stay small. */
    static File modelDir(Context ctx, String lang) {
        String dir = "ar-DZ".equals(lang) ? "ar" : lang;
        return new File(ctx.getExternalFilesDir("models"), dir);
    }

    static String displayName(String lang) {
        switch (lang) {
            case "ar-DZ": return "الدارجة";
            case "fr": return "Français";
            default: return "English";
        }
    }
}
