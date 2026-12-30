package android.content;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;

import java.io.File;

public abstract class Context {
    public static final String ACCOUNT_SERVICE = "account";
    public static final int MODE_PRIVATE = 0;

    public abstract Context getApplicationContext();

    public abstract String getPackageName();

    public abstract ApplicationInfo getApplicationInfo();

    public abstract PackageManager getPackageManager();

    public abstract ContentResolver getContentResolver();

    public abstract File getFilesDir();

    public abstract File getNoBackupFilesDir();

    public abstract File getCacheDir();

    public abstract SharedPreferences getSharedPreferences(String name, int mode);

    public abstract Object getSystemService(String name);

    public final <T> T getSystemService(Class<T> service) {
        return service.cast(getSystemService(service.getSimpleName()));
    }

    public Resources getResources() {
        return new Resources();
    }

    public abstract void startActivity(Intent intent);
}
