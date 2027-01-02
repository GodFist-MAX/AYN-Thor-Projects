package dev.thorfiles.cloud;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Consumer;

/** All cloud accounts in one tree, where each of them is a folder at the top. */
public final class CloudSource implements FileSource {
    public static final String ID = "cloud";

    private final Accounts accounts;

    CloudSource(Accounts accounts) {
        this.accounts = accounts;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Cloud storage";
    }

    @Override
    public Set<Can> can() {
        Set<Can> can = EnumSet.of(Can.WRITE, Can.MOVE, Can.COPY_INSIDE, Can.SPACE, Can.FAR);
        for (Account a : accounts.all()) can.addAll(a.branch.can());
        return can;
    }

    private static String top(String path) {
        int i = path.indexOf('/', 1);
        return i < 0 ? path.substring(1) : path.substring(1, i);
    }

    private static String rest(String path) {
        int i = path.indexOf('/', 1);
        return i < 0 ? "/" : path.substring(i);
    }

    /** Whether the path is the folder of an account, or what would be one. */
    private static boolean isTop(String path) {
        return path.indexOf('/', 1) < 0;
    }

    private Account account(String path) throws SourceException {
        Account a = accounts.named(top(path));
        if (a == null) throw new SourceException(Kind.NOT_FOUND, "There is no account “" + top(path) + "”.");
        return a;
    }

    private static FileItem item(Account a) {
        return FileItem.folder("/" + a.name, -1);
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) return FileItem.folder("/", -1);
        Account a = accounts.named(top(path));
        if (a == null) return null;
        if (isTop(path)) return item(a);
        FileItem i = a.branch.stat(rest(path), stop);
        return i == null ? null : new FileItem(path, i.folder, i.link, i.size, i.modified);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        stop.check();
        if (folder.equals("/")) {
            for (Account a : accounts.all()) out.accept(item(a));
            return;
        }
        Account a = account(folder);
        String top = "/" + a.name;
        a.branch.list(rest(folder), i -> out.accept(new FileItem(top + i.path, i.folder, i.link, i.size, i.modified)), stop);
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        if (path.equals("/")) throw new SourceException(Kind.UNSUPPORTED, "“" + name() + "” is a folder.");
        return account(path).branch.open(rest(path), stop);
    }

    private SourceException onlyAccounts() {
        return new SourceException(Kind.DENIED, "Only accounts go here. Add one in Settings › Cloud storage.");
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        if (isTop(path)) throw onlyAccounts();
        return account(path).branch.write(rest(path), size, replace, stop);
    }

    @Override
    public void makeFolder(String path) throws IOException {
        if (isTop(path)) throw accounts.named(top(path)) == null ? onlyAccounts() : new SourceException(Kind.EXISTS, "“" + top(path) + "” is there already.");
        account(path).branch.makeFolder(rest(path));
    }

    /** To another name for an account, this gives its folder that name. Nothing changes at the service. */
    @Override
    public void move(String from, String to) throws IOException {
        Account a = account(from);
        if (isTop(from) && isTop(to) && !to.equals("/")) {
            accounts.rename(a, top(to));
            return;
        }
        if (isTop(from) || isTop(to)) throw onlyAccounts();
        if (account(to) != a) throw new SourceException(Kind.UNSUPPORTED, "“" + top(to) + "” is another account.");
        a.branch.move(rest(from), rest(to));
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        if (isTop(to)) throw onlyAccounts();
        Account a = account(from);
        return !isTop(from) && account(to) == a && a.branch.copyInside(rest(from), rest(to), stop);
    }

    @Override
    public void delete(String path) throws IOException {
        if (path.equals("/")) throw new SourceException(Kind.DENIED, "“" + name() + "” can't be deleted.");
        Account a = account(path);
        if (isTop(path)) throw new SourceException(Kind.DENIED, "“" + a.name + "” is an account. Sign out in Settings › Cloud storage.");
        a.branch.delete(rest(path));
    }

    /** Puts a file or a whole folder into the service's own trash. Gives back a note for {@link #restore}. */
    public String trash(String path, Stop stop) throws IOException {
        Account a = account(path);
        if (isTop(path)) throw new SourceException(Kind.DENIED, "“" + a.name + "” is an account. Sign out in Settings › Cloud storage.");
        return a.id + " " + a.branch.trash(rest(path), stop);
    }

    public void restore(String note, Stop stop) throws IOException {
        int i = note.indexOf(' ');
        Account a = accounts.of(note.substring(0, Math.max(0, i)));
        if (a == null) throw new SourceException(Kind.NOT_FOUND, "The account isn't signed in any more.");
        a.branch.restore(note.substring(i + 1), stop);
    }

    @Override
    public void setTime(String path, long modified) throws IOException {
        if (isTop(path)) throw onlyAccounts();
        account(path).branch.setTime(rest(path), modified);
    }

    @Override
    public Space space(String path) throws IOException {
        return path.equals("/") ? null : account(path).branch.space(rest(path));
    }

    /** A service doesn't tell, unless the app kept asking it. */
    @Override
    public Closeable watch(String folder, Runnable changed) {
        return null;
    }

    @Override
    public String volume(String path) {
        return path.equals("/") ? "/" : "/" + top(path);
    }

    @Override
    public String follow(String link, Stop stop) throws IOException {
        if (isTop(link)) return null;
        Account a = account(link);
        String to = a.branch.follow(rest(link), stop);
        return to == null ? null : to.equals("/") ? "/" + a.name : "/" + a.name + to;
    }

    /** The page of an item on its service's website, or null. */
    public String page(String path, Stop stop) throws IOException {
        return path.equals("/") ? null : account(path).branch.page(rest(path), stop);
    }

    /** The account whose folder this is in, or null. */
    public Account of(String path) {
        return accounts.named(top(path));
    }
}
