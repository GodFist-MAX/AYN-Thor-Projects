package dev.crosswave.launcher;

import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * Shell commands through Shizuku, when it is running and has said yes to Crosswave. Apps targeting
 * Android 10+ may not switch Wi-Fi or Bluetooth themselves; the shell user may (cmd wifi, cmd bluetooth_manager).
 */
final class Shell {
    static final class Result {
        int code;
        String out = "", err = "";
    }

    static final int REQUEST = 7311;

    private Shell() {
    }

    static boolean running() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean granted() {
        try {
            return running() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shows Shizuku's "allow Crosswave?" dialog. */
    static void request() {
        try {
            if (running() && !granted()) Shizuku.requestPermission(REQUEST);
        } catch (Throwable t) {
            Log.w(App.TAG, "shizuku request: " + t);
        }
    }

    /** "missing", "stopped", "running" (not allowed yet) or "granted". */
    static String state(android.content.Context c) {
        if (c.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api") == null && !running()) return "missing";
        if (!running()) return "stopped";
        return granted() ? "granted" : "running";
    }

    static Result run(String cmd, long timeoutMs) throws Exception {
        IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        if (svc == null) throw new IllegalStateException("Shizuku isn't running");
        IRemoteProcess p = svc.newProcess(new String[]{"sh", "-c", cmd}, null, null);
        Result r = new Result();
        try {
            ParcelFileDescriptor in = p.getOutputStream();
            if (in != null) in.close();
        } catch (Exception ignored) {
        }
        // Drain both streams beside the wait. Reading stdout first never reaches the timeout when a
        // child keeps the pipe open, and that call is what freezes the quick menu.
        ParcelFileDescriptor outFd = outOf(p);
        ParcelFileDescriptor errFd = errOf(p);
        String[] outBox = {""}, errBox = {""};
        Thread outReader = new Thread(() -> outBox[0] = drain(outFd), "shizuku-out");
        Thread errReader = new Thread(() -> errBox[0] = drain(errFd), "shizuku-err");
        outReader.setDaemon(true);
        errReader.setDaemon(true);
        outReader.start();
        errReader.start();
        boolean done = false;
        try {
            done = p.waitForTimeout(timeoutMs, "MILLISECONDS");
            r.code = done ? p.exitValue() : -1;
        } finally {
            if (!done) {
                try {
                    p.destroy();
                } catch (Exception ignored) {
                }
                close(outFd);
                close(errFd);
            }
            join(outReader);
            join(errReader);
            r.out = outBox[0];
            r.err = errBox[0];
        }
        return r;
    }

    private static void join(Thread t) {
        try {
            t.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void close(ParcelFileDescriptor fd) {
        if (fd == null) return;
        try {
            fd.close();
        } catch (Exception ignored) {
        }
    }

    private static ParcelFileDescriptor outOf(IRemoteProcess p) {
        try {
            return p.getInputStream();
        } catch (Exception e) {
            return null;
        }
    }

    private static ParcelFileDescriptor errOf(IRemoteProcess p) {
        try {
            return p.getErrorStream();
        } catch (Exception e) {
            return null;
        }
    }

    private static String drain(ParcelFileDescriptor fd) {
        if (fd == null) return "";
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            String s = new String(Util.readAll(in), StandardCharsets.UTF_8);
            return s.length() > 64 * 1024 ? s.substring(s.length() - 64 * 1024) : s;
        } catch (Exception e) {
            return "";
        }
    }
}
