package android.content.pm;

public class ApplicationInfo {
    public CharSequence nonLocalizedLabel;

    public CharSequence loadLabel(PackageManager packages) {
        return nonLocalizedLabel;
    }
}
