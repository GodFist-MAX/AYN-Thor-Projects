package dev.thorfiles.elevated;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.Arrays;

/** Owner, group, mode and SELinux label. In the shared storage and on cards, Android sets them by itself. */
final class FileRights implements Rights {
    private static final String LABEL = "security.selinux", HELD = "/proc/self/fd";
    /** Linux's own number for a descriptor that only stands for the place. Android's list of constants leaves it out. */
    private static final int O_PATH = 0x200000;

    /** A descriptor. The path to it in HELD is a link that the kernel itself follows, straight to the file or folder. */
    private static final class Grip implements Held {
        final StructStat what;
        private final ParcelFileDescriptor held;
        private final File real, way;

        /** With O_NOFOLLOW, a link is held itself and not what it leads to. */
        Grip(File f, int flags) throws IOException {
            try {
                FileDescriptor found = Os.open(f.getPath(), O_PATH | OsConstants.O_CLOEXEC | flags, 0);
                try {
                    held = ParcelFileDescriptor.dup(found);
                } finally {
                    Os.close(found);
                }
                way = new File(HELD, String.valueOf(held.getFd()));
                real = new File(Os.readlink(way.getPath()));
                what = Os.fstat(held.getFileDescriptor());
            } catch (ErrnoException e) {
                throw new IOException(e);
            }
        }

        @Override
        public File real() {
            return real;
        }

        @Override
        public File way() {
            return way;
        }

        @Override
        public void close() {
            try {
                held.close();
            } catch (IOException ignored) {
                // Nothing was written through it.
            }
        }

        boolean isLink() {
            return OsConstants.S_ISLNK(what.st_mode);
        }

        boolean isByItself() {
            String p = real.getPath();
            return p.startsWith("/storage/") || p.startsWith("/mnt/") && !p.startsWith("/mnt/expand/");
        }

        /** Null where files have none. */
        byte[] label() {
            try {
                return Os.getxattr(way.getPath(), LABEL);
            } catch (ErrnoException e) {
                return null;
            }
        }
    }

    @Override
    public Held hold(File f) throws IOException {
        return new Grip(f, 0);
    }

    /** The app that the folder belongs to could put a link in the place of each of the two, so none is followed. */
    private static Grip itself(File f) throws IOException {
        return new Grip(f, HELD.equals(f.getParent()) ? 0 : OsConstants.O_NOFOLLOW);
    }

    @Override
    public void give(File model, File item) throws IOException {
        try (Grip to = itself(item)) {
            if (to.isByItself()) return;
            try (Grip from = itself(model)) {
                if (from.isLink() || to.isLink()) throw new IOException("a link came in between");
                StructStat want = from.what, is = to.what;
                int mode = want.st_mode & 07777;
                if (OsConstants.S_ISDIR(want.st_mode) && !OsConstants.S_ISDIR(is.st_mode)) mode &= 0666;
                String at = to.way.getPath();
                if (want.st_uid != is.st_uid || want.st_gid != is.st_gid) Os.chown(at, want.st_uid, want.st_gid);
                // After the owner, because a new one takes some of the rights away.
                if ((Os.stat(at).st_mode & 07777) != mode) Os.chmod(at, mode);
                byte[] label = from.label();
                if (label != null && !Arrays.equals(label, to.label())) Os.setxattr(at, LABEL, label, 0);
            }
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    @Override
    public boolean same(File folder, File other) throws IOException {
        try (Grip a = new Grip(folder, 0); Grip b = new Grip(other, 0)) {
            return a.isByItself() && b.isByItself()
                    || a.what.st_uid == b.what.st_uid && a.what.st_gid == b.what.st_gid && Arrays.equals(a.label(), b.label());
        }
    }
}
