package dev.crossbeat.core;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Tells which certificate an installed app is signed with at the moment. */
final class Signers {
    private Signers() {
    }

    /**
     * The fingerprint as {@code AB:CD:…}. An app signed with several certificates has several, sorted and joined by
     * commas.
     *
     * @param algorithm SHA-256 or SHA-1
     */
    static String fingerprint(PackageManager packages, String packageName, String algorithm) throws PackageManager.NameNotFoundException {
        PackageInfo info = packages.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
        // Only the current ones: certificates from before a key rotation don't count.
        Signature[] now = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        if (now == null || now.length == 0) throw new PackageManager.NameNotFoundException(packageName);
        List<String> prints = new ArrayList<>();
        for (Signature s : now) prints.add(hex(digest(algorithm, s.toByteArray()), ":"));
        Collections.sort(prints);
        return String.join(",", prints);
    }

    static byte[] digest(String algorithm, byte[] data) {
        try {
            return MessageDigest.getInstance(algorithm).digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(algorithm, e);
        }
    }

    static String hex(byte[] data, String between) {
        StringBuilder b = new StringBuilder();
        for (byte x : data) b.append(b.length() == 0 ? "" : between).append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return b.toString().toUpperCase(Locale.ROOT);
    }
}
