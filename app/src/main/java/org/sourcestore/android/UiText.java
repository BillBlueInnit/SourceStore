package org.sourcestore.android;

import android.content.Context;
import android.content.res.Configuration;
import android.os.LocaleList;

import androidx.annotation.StringRes;

/** Shares the app language with download, installation, and verification workers. */
final class UiText {
    private static volatile Context localized;

    private UiText() {}

    static void configure(Context context) {
        Context application = context.getApplicationContext();
        Configuration config = new Configuration(application.getResources().getConfiguration());
        config.setLocales(context.getResources().getConfiguration().getLocales());
        localized = application.createConfigurationContext(config);
    }

    static String get(@StringRes int resource, String fallback) {
        var context = localized;
        return context == null ? fallback : context.getString(resource);
    }

    static boolean startsWith(String value, @StringRes int resource, String original) {
        if (value.startsWith(original)) return true;
        var context = localized;
        if (context == null) return false;
        Configuration english = new Configuration(context.getResources().getConfiguration());
        english.setLocales(LocaleList.forLanguageTags("en"));
        return value.startsWith(context.createConfigurationContext(english).getString(resource));
    }
}
