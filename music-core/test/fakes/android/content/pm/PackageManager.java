package android.content.pm;

import android.content.Intent;

import java.util.List;

public abstract class PackageManager {
    public static final int GET_META_DATA = 0x80, GET_SIGNING_CERTIFICATES = 0x08000000;

    public static class NameNotFoundException extends Exception {
        public NameNotFoundException(String name) {
            super(name);
        }
    }

    public static class Flags {
        public final long value;

        Flags(long value) {
            this.value = value;
        }
    }

    public static final class PackageInfoFlags extends Flags {
        private PackageInfoFlags(long value) {
            super(value);
        }

        public static PackageInfoFlags of(long value) {
            return new PackageInfoFlags(value);
        }
    }

    public static final class ResolveInfoFlags extends Flags {
        private ResolveInfoFlags(long value) {
            super(value);
        }

        public static ResolveInfoFlags of(long value) {
            return new ResolveInfoFlags(value);
        }
    }

    public static final class ComponentInfoFlags extends Flags {
        private ComponentInfoFlags(long value) {
            super(value);
        }

        public static ComponentInfoFlags of(long value) {
            return new ComponentInfoFlags(value);
        }
    }

    public abstract PackageInfo getPackageInfo(String packageName, PackageInfoFlags flags) throws NameNotFoundException;

    public abstract List<ResolveInfo> queryIntentServices(Intent intent, ResolveInfoFlags flags);

    public abstract ProviderInfo resolveContentProvider(String authority, ComponentInfoFlags flags);

    public abstract Intent getLaunchIntentForPackage(String packageName);
}
