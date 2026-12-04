package org.sourcestore.android;

import android.app.Application;
import androidx.appcompat.app.AppCompatDelegate;
import com.google.android.material.color.DynamicColors;

public final class StoreApplication extends Application {
    private DownloadTasks downloads;

    DownloadTasks downloads() { return downloads; }

    @Override public void onCreate() {
        super.onCreate();
        downloads = new DownloadTasks(this);
        AppCompatDelegate.setDefaultNightMode(StoreRepository.preferences(this).getInt(
                Management.APPEARANCE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM));
        DynamicColors.applyToActivitiesIfAvailable(this);
        IconImages.register(this);
        Updates.schedule(this);
    }
}
