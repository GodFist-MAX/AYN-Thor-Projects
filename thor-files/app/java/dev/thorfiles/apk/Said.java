package dev.thorfiles.apk;

/** What Android says when it doesn't install or remove an app, in words that help. */
final class Said {
    private static final String[][] WORDS = {
            {"INSTALL_FAILED_UPDATE_INCOMPATIBLE", "The app that is installed was signed by somebody else. Android can't replace it. Uninstall it first if you want this one. That deletes its data."},
            {"INSTALL_FAILED_VERSION_DOWNGRADE", "A newer version is installed already. Android doesn't go back to an older one. Uninstall the newer one first if you want this one. That deletes its data."},
            {"INSTALL_FAILED_INSUFFICIENT_STORAGE", "There isn't enough space for it on this device."},
            {"INSTALL_FAILED_NO_MATCHING_ABIS", "It has no code for this device's processor."},
            {"INSTALL_FAILED_CPU_ABI_INCOMPATIBLE", "It has no code for this device's processor."},
            {"INSTALL_FAILED_OLDER_SDK", "It needs a newer version of Android."},
            {"INSTALL_FAILED_NEWER_SDK", "It was made for an older version of Android only."},
            {"INSTALL_FAILED_DEPRECATED_SDK_VERSION", "It was made for a very old version of Android. Android doesn't install such apps any more."},
            {"INSTALL_FAILED_MISSING_SPLIT", "A part that it needs is missing."},
            {"INSTALL_FAILED_MISSING_SHARED_LIBRARY", "It needs a library that this device doesn't have."},
            {"INSTALL_FAILED_MISSING_FEATURE", "It needs something that this device doesn't have."},
            {"INSTALL_FAILED_CONFLICTING_PROVIDER", "Another app uses a name that belongs to this one. Only one of them can be installed."},
            {"INSTALL_FAILED_DUPLICATE_PERMISSION", "Another app has a permission with the same name. Only one of them can be installed."},
            {"INSTALL_FAILED_DUPLICATE_PACKAGE", "An app with the same name is installed already."},
            {"INSTALL_FAILED_SHARED_USER_INCOMPATIBLE", "It wants to share data with an app that somebody else signed."},
            {"INSTALL_FAILED_NO_SHARED_USER", "It wants to share data with an app that isn't installed."},
            {"INSTALL_FAILED_TEST_ONLY", "This is a test version. Android only takes those from a computer."},
            {"INSTALL_FAILED_USER_RESTRICTED", "Installing apps isn't allowed on this device."},
            {"INSTALL_FAILED_VERIFICATION_TIMEOUT", "The check for harmful apps took too long."},
            {"INSTALL_FAILED_VERIFICATION_FAILURE", "The check for harmful apps stopped it."},
            {"INSTALL_FAILED_REJECTED_BY_BUILDTYPE", "This version of Android doesn't take it."},
            {"INSTALL_FAILED_BAD_SIGNATURE", "Its signature isn't valid."},
            {"INSTALL_FAILED_WRONG_INSTALLED_VERSION", "Another version is installed than the one that these parts belong to."},
            {"INSTALL_FAILED_PACKAGE_CHANGED", "The app changed while it was being installed."},
            {"INSTALL_FAILED_DEXOPT", "Android couldn't get it ready. Maybe there isn't enough space."},
            {"INSTALL_FAILED_ABORTED", "It was stopped."},
            {"INSTALL_FAILED_INVALID_APK", "Its parts don't fit together, or one of them is damaged."},
            {"INSTALL_PARSE_FAILED_NO_CERTIFICATES", "It isn't signed, or its signature isn't valid."},
            {"INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES", "Its parts were signed by different people."},
            {"INSTALL_PARSE_FAILED", "Android can't read it."},
            {"INSTALL_BASELINE_PROFILE_FAILED", "Android couldn't get it ready."},
            {"DELETE_FAILED_DEVICE_POLICY_MANAGER", "It looks after this device. Take that right from it in Android's settings first."},
            {"DELETE_FAILED_USER_RESTRICTED", "Uninstalling apps isn't allowed on this device."},
            {"DELETE_FAILED_OWNER_BLOCKED", "It looks after this device and can't be uninstalled."},
            {"DELETE_FAILED_USED_SHARED_LIBRARY", "Other apps need it."},
            {"DELETE_FAILED_APP_PINNED", "It is pinned to the screen."},
            {"DELETE_FAILED_ABORTED", "It was stopped."},
    };
    /** In the order of the numbers from PackageInstaller.STATUS_FAILURE on. */
    private static final String[] STATUS = {"Android didn't install it.", "Something on this device doesn't allow it.", "It was stopped.", "Its parts don't fit together, or one of them is damaged.",
            "It doesn't go together with an app that is installed.", "There isn't enough space for it on this device.", "It doesn't run on this device.", "It took too long."};

    private Said() {
    }

    /** @param words what Android adds to the number, such as "INSTALL_FAILED_OLDER_SDK: …", or null */
    static String why(int status, String words) {
        if (words != null) for (String[] w : WORDS) if (words.contains(w[0])) return w[1];
        return STATUS[status >= 1 && status <= STATUS.length ? status - 1 : 0];
    }
}
