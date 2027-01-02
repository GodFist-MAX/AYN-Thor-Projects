package dev.thorfiles.apk;

import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;

/** What this part adds to the app: packages show what is in them and can be installed, and installed apps can be backed up. */
public final class ApkPart implements Part {
    @Override
    public void register(Registry r) {
        r.opener(new PackageOpener());
        r.opener(new XmlOpener());
        r.thumbs(new AppThumbs());
        Apps.register(r);
        r.life(new Front());
    }
}
