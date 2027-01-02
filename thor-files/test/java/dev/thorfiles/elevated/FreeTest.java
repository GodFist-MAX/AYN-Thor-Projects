package dev.thorfiles.elevated;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

public class FreeTest {
    @Test
    public void whatBelongsToPeopleAndApps() {
        for (String p : new String[] {"/storage/emulated/0/a", "/storage/emulated/0/Android/data/org.example/x", "/storage/emulated/10/a", "/storage/1234-ABCD/a",
                "/storage/0b1c2d3e-0001-4000-8000-0123456789ab/a/b", "/data/media/0/a", "/mnt/media_rw/1234-ABCD/a", "/mnt/user/0/emulated/0/a",
                "/mnt/user/0/1234-ABCD/a", "/mnt/pass_through/0/emulated/0/a", "/mnt/runtime/write/emulated/0/a", "/mnt/expand/0b1c/media/0/a",
                "/mnt/expand/0b1c/user/0/org.example/a", "/data/data/org.example/a", "/data/user/0/org.example/a", "/data/user_de/10/org.example/a/b",
                "/data/local/tmp/a", "/storage/emulated/0/a\nb", "/data/data/org.example/a\nb"}) {
            Check.that(Free.is(p), p);
        }
        for (String p : new String[] {"/", "/a", "/system/a", "/system/storage/emulated/0/a", "/vendor/a", "/data/a", "/data/app/a/b", "/data/system/a",
                "/data/adb/modules/a", "/data/data/org.example", "/data/user/0/org.example", "/data/user/0", "/data/user", "/data/local/a", "/data/local/tmp",
                "/storage", "/storage/a", "/storage/emulated", "/storage/emulated/0", "/storage/emulated/x/a", "/storage/emulated/obb/a", "/storage/self/primary",
                "/storage/self/primary/a", "/storage/1234-ABCD", "/mnt/a", "/mnt/media_rw/1234-ABCD", "/mnt/vendor/persist/a", "/mnt/user/0/self/primary",
                "/mnt/expand/0b1c/app/a", "/data/media/0", "/data/media/a", "/data/mediadrm/0/a", "/data/media/0/", "/data/data", "/apex/a", "/proc/a", "/sys/a",
                "/dev/block/a", "/sdcard/a"}) {
            Check.that(!Free.is(p), p);
        }
    }

    @Test
    public void whatOneYesCountsFor() {
        Check.same("/system", Free.area("/system/etc/hosts"));
        Check.same("/system", Free.area("/system"));
        Check.same("/data/app", Free.area("/data/app/x/base.apk"));
        Check.same("/data/app", Free.area("/data/app"));
        Check.same("/data", Free.area("/data"));
        Check.same("/new", Free.area("/new"));
        Check.same("/storage", Free.area("/storage/emulated/0"));
    }

    @Test
    public void volumes() {
        Check.same("/storage/emulated/0", Free.volume("/storage/emulated/0/Android/data"));
        Check.same("/storage/emulated/0", Free.volume("/storage/emulated/0"));
        Check.same("/storage/emulated/0", Free.volume("/sdcard/Download"));
        Check.same("/storage/1234-ABCD", Free.volume("/storage/1234-ABCD/a/b"));
        Check.same("/data/media/0", Free.volume("/data/media/0/a"));
        Check.same("/data", Free.volume("/data/data/org.example/a"));
        Check.same("/data", Free.volume("/data"));
        Check.same("/", Free.volume("/database"));
        Check.same("/", Free.volume("/system/etc"));
        Check.same("/", Free.volume("/"));
        Check.same(null, Free.shared("/data/local/tmp"));
    }

    @Test
    public void whoseFolderItIs() {
        for (String p : new String[] {"/data/data/org.example", "/data/data/org.example/files/a", "/data/user/0/org.example/a", "/data/user_de/0/org.example",
                "/mnt/expand/0b1c/user/0/org.example/a", "/storage/emulated/0/Android/data/org.example", "/storage/emulated/0/Android/obb/org.example/main.obb",
                "/data/media/0/Android/media/org.example/a", "/sdcard/Android/data/org.example/a", "/storage/emulated/0/android/DATA/org.example/a",
                "/storage/1234-ABCD/Android/data/org.example/a", "/mnt/media_rw/1234-ABCD/Android/data/org.example/a", "/data/data/org.example/a\nb"}) {
            Check.same("0 org.example", Free.app(p), p);
        }
        Check.same("10 org.example", Free.app("/data/user/10/org.example/a"));
        Check.same("10 org.example", Free.app("/storage/emulated/10/Android/data/org.example/a"));
        for (String p : new String[] {"/", "/data/data", "/data/user/0", "/data/app/org.example/base.apk", "/data/local/tmp/a", "/storage/emulated/0/Android/data",
                "/storage/emulated/0/Download/Android/data/org.example/a", "/storage/emulated/0/Android", "/storage/emulated/0", "/system/etc"}) {
            Check.same(null, Free.app(p), p);
        }
    }

    @Test
    public void oneTextForAllTheWaysToAPlace() {
        for (String p : new String[] {"/storage/emulated/0/a/b", "/sdcard/a/b", "/storage/self/primary/a/b", "/data/media/0/a/b", "/mnt/user/0/emulated/0/a/b",
                "/mnt/pass_through/0/emulated/0/a/b", "/mnt/runtime/write/emulated/0/a/b", "/mnt/expand/0b1c/media/0/a/b"}) {
            Check.same("/storage/emulated/0/a/b", Free.shown(p), p);
        }
        for (String p : new String[] {"/storage/1234-ABCD/a", "/mnt/media_rw/1234-ABCD/a", "/mnt/user/0/1234-ABCD/a"}) Check.same("/storage/1234-ABCD/a", Free.shown(p), p);
        Check.same("/storage/emulated/0", Free.shown("/data/media/0"));
        Check.same(null, Free.shown("/data/data/org.example/a"));
        Check.same(null, Free.shown("/system"));
    }
}
