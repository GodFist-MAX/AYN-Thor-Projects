package com.example.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeSet;

/** The apps that may use this extension, each with the certificate that the user saw when approving it. */
public final class Approvals {
    private final Context context;
    /** Package names, each with the SHA-256 of its signing certificate. */
    private final SharedPreferences approved, waiting;

    public Approvals(Context context) {
        this.context = context;
        approved = context.getSharedPreferences("approved", Context.MODE_PRIVATE);
        waiting = context.getSharedPreferences("waiting", Context.MODE_PRIVATE);
    }

    /** Whether the user approved this app, and it's still signed with the same certificate. */
    public boolean allows(String packageName) {
        String now = certificate(packageName);
        return now != null && now.equals(approved.getString(packageName, null));
    }

    /** Remembers that this app asks, and returns whether it's approved already. */
    public boolean request(String packageName) {
        if (allows(packageName)) return true;
        String now = certificate(packageName);
        if (now != null) waiting.edit().putString(packageName, now).apply();
        return false;
    }

    /** For this extension's own screen: the apps that wait for the user, each with its certificate. */
    public Map<String, ?> waiting() {
        return waiting.getAll();
    }

    /** For the same screen: the apps that were approved. */
    public Map<String, ?> approved() {
        return approved.getAll();
    }

    /** @param certificate the one that the screen showed, not the one that the app has by now */
    public void approve(String packageName, String certificate) {
        waiting.edit().remove(packageName).apply();
        approved.edit().putString(packageName, certificate).apply();
    }

    /** The user said no, or takes the approval back. */
    public void remove(String packageName) {
        waiting.edit().remove(packageName).apply();
        approved.edit().remove(packageName).apply();
    }

    /** The SHA-256 of the app's signing certificate as it is now, or null when there is no such app. */
    private String certificate(String packageName) {
        if (packageName == null) return null;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            // Nearly every app has one. When there are several, they count together.
            TreeSet<String> all = new TreeSet<>();
            for (Signature s : info.signingInfo.getApkContentsSigners()) {
                StringBuilder hex = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) hex.append(String.format("%02X", b));
                all.add(hex.toString());
            }
            return all.isEmpty() ? null : String.join(",", all);
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException e) {
            return null;
        }
    }
}
