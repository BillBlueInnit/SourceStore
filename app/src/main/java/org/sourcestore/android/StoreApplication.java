package org.sourcestore.android;

import android.app.Application;
import androidx.appcompat.app.AppCompatDelegate;
import com.google.android.material.color.DynamicColors;

public final class StoreApplication extends Application {
    private DownloadTasks downloads;

    DownloadTasks downloads() { return downloads; }

    static DownloadTasks downloads(android.content.Context context) {
        var app = context.getApplicationContext();
        return app instanceof StoreApplication storeApp ? storeApp.downloads() : null;
    }

    @Override public void onCreate() {
        super.onCreate();
        downloads = new DownloadTasks(this);
        AppCompatDelegate.setDefaultNightMode(StoreRepository.preferences(this).getInt(
                Management.APPEARANCE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM));
        DynamicColors.applyToActivitiesIfAvailable(this);
        com.bumptech.glide.Glide.init(this, new com.bumptech.glide.GlideBuilder()
                .setSourceExecutor(com.bumptech.glide.load.engine.executor.GlideExecutor.newSourceBuilder()
                        .setThreadCount(8).setName("icon-source").build()));
        IconImages.register(this);
        Updates.schedule(this);
    }
}
