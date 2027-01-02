package dev.thorfiles.vault;

import dev.thorfiles.app.FolderFile;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.io.File;
import java.io.IOException;

/** Opens a vault from its key file, and from its folder once the app knows it. */
final class VaultFolder implements FolderFile {
    private final Vaults vaults;

    VaultFolder(Vaults vaults) {
        this.vaults = vaults;
    }

    @Override
    public String name() {
        return "Open this vault";
    }

    @Override
    public Icon icon() {
        return Icons.SAFE;
    }

    @Override
    public boolean fits(FileSource source, FileItem item) {
        // Other programs have files with such names too, but not with exactly this size.
        if (!item.folder) return item.size == KeyFile.SIZE && Vault.isKey(item.name);
        File f = source.file(item.path);
        return f != null && vaults.at(f) != null;
    }

    @Override
    public boolean opensSo(FileItem item) {
        return true;
    }

    @Override
    public String source(Spot file) throws IOException {
        return vaults.find(Vaults.real(file).isDirectory() ? file : file.up());
    }
}
