package dev.thorfiles.elevated;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

/** Owner, group, mode and SELinux label. In the shared storage and on cards, Android sets them by itself. */
final class FileRights implements Rights {
    private static final String LABEL = "security.selinux";

    private static boolean byItself(File f) {
        return f.getPath().startsWith("/storage/") || f.getPath().startsWith("/mnt/") && !f.getPath().startsWith("/mnt/expand/");
    }

    @Override
    public void give(File model, File item) throws IOException {
        if (byItself(item)) return;
        String from = model.getPath(), to = item.getPath();
        try {
            StructStat want = Os.stat(from), is = Os.lstat(to);
            int mode = want.st_mode & 07777;
            if (OsConstants.S_ISDIR(want.st_mode) && !OsConstants.S_ISDIR(is.st_mode)) mode &= 0666;
            if (want.st_uid != is.st_uid || want.st_gid != is.st_gid) Os.chown(to, want.st_uid, want.st_gid);
            // After the owner, because a new one takes some of the rights away.
            if ((Os.lstat(to).st_mode & 07777) != mode) Os.chmod(to, mode);
            byte[] label = label(from);
            if (label != null && !Arrays.equals(label, label(to))) Os.setxattr(to, LABEL, label, 0);
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    @Override
    public boolean same(File folder, File other) throws IOException {
        if (byItself(folder) && byItself(other)) return true;
        try {
            StructStat a = Os.stat(folder.getPath()), b = Os.stat(other.getPath());
            return a.st_uid == b.st_uid && a.st_gid == b.st_gid && Arrays.equals(label(folder.getPath()), label(other.getPath()));
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    /** Null where files have none. */
    private static byte[] label(String path) {
        try {
            return Os.getxattr(path, LABEL);
        } catch (ErrnoException e) {
            return null;
        }
    }
}
