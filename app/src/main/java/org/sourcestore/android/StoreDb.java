package org.sourcestore.android;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.Room;
import androidx.room.RoomDatabase;

import java.util.List;

@Database(entities = {StoreDb.Subscription.class, StoreDb.Probe.class, StoreDb.Imported.class, StoreDb.InstallLog.class},
        version = 1, exportSchema = false)
abstract class StoreDb extends RoomDatabase {
    private static StoreDb instance;
    abstract StoreDao data();

    static synchronized StoreDb get(Context context) {
        if (instance == null) instance = Room.databaseBuilder(context.getApplicationContext(),
                StoreDb.class, "sourcestore.db").build();
        return instance;
    }

    @Entity(tableName = "subscriptions")
    static class Subscription {
        @PrimaryKey @NonNull public String url = "";
        @NonNull public String sourceId = "";
        @NonNull public String json = "";
        public boolean enabled = true;
        public long checkedAt;
        public long goodAt;
        @NonNull public String error = "";
    }

    @Entity(tableName = "probes")
    static class Probe {
        @PrimaryKey @NonNull public String channel = "";
        public long checkedAt;
        public long verifiedAt;
        public long versionCode;
        @NonNull public String versionName = "";
        @NonNull public String releaseLabel = "";
        @NonNull public String error = "";
    }

    @Entity(tableName = "imported")
    static class Imported {
        @PrimaryKey @NonNull public String packageName = "";
        @NonNull public String json = "";
        public boolean trackOnly;
    }

    @Entity(tableName = "install_log")
    static class InstallLog {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String packageName = "";
        @NonNull public String mode = "";
        @NonNull public String result = "";
        public long startedAt;
        public boolean pending;
    }

    @Dao
    interface StoreDao {
        @Query("SELECT * FROM subscriptions ORDER BY url") List<Subscription> feeds();
        @Query("SELECT * FROM subscriptions WHERE url = :url") Subscription feed(String url);
        @Insert(onConflict = OnConflictStrategy.IGNORE) long addFeed(Subscription feed);
        @Query("UPDATE subscriptions SET enabled = :enabled WHERE url = :url") void enable(String url, boolean enabled);
        @Query("DELETE FROM subscriptions WHERE url = :url") void deleteFeed(String url);
        @Query("UPDATE subscriptions SET sourceId = :sourceId, json = :json, checkedAt = :when, goodAt = :when, error = '' WHERE url = :url AND enabled = 1 AND checkedAt <= :when")
        void feedSuccess(String url, String sourceId, String json, long when);
        @Query("UPDATE subscriptions SET checkedAt = :when, error = :error WHERE url = :url AND enabled = 1 AND checkedAt <= :when")
        void feedFailure(String url, long when, String error);

        @Query("SELECT * FROM probes") List<Probe> probes();
        @Query("SELECT * FROM probes WHERE channel = :channel") Probe probe(String channel);
        @Insert(onConflict = OnConflictStrategy.REPLACE) void probe(Probe probe);

        @Query("SELECT * FROM imported ORDER BY packageName") List<Imported> imports();
        @Query("SELECT * FROM imported WHERE packageName = :packageName") Imported imported(String packageName);
        @Insert(onConflict = OnConflictStrategy.IGNORE) void insertImport(Imported app);
        @Query("UPDATE imported SET json = :json WHERE packageName = :packageName") void editImport(String packageName, String json);
        @Query("DELETE FROM imported WHERE packageName = :packageName") void deleteImport(String packageName);

        @Query("SELECT * FROM install_log ORDER BY startedAt DESC LIMIT 100") List<InstallLog> history();
        @Insert(onConflict = OnConflictStrategy.ABORT) void startInstall(InstallLog row);
        @Query("SELECT * FROM install_log WHERE id = :id") InstallLog install(String id);
        @Query("SELECT * FROM install_log WHERE packageName = :pkg AND pending = 1 AND startedAt > :since LIMIT 1")
        InstallLog pendingInstall(String pkg, long since);
        @Query("SELECT id FROM install_log WHERE packageName = :pkg AND pending = 1 ORDER BY startedAt DESC")
        List<String> pendingInstalls(String pkg);
        @Query("UPDATE install_log SET result = :result, pending = :pending WHERE id = :id AND pending = 1")
        int endInstall(String id, String result, boolean pending);
        @Query("DELETE FROM install_log WHERE id = :id") void deleteLog(String id);
        @Query("DELETE FROM install_log WHERE pending = 0") void clearHistory();
    }
}
