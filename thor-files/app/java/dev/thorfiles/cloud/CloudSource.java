package dev.thorfiles.cloud;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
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

    /** What at least one of the services can. The others say so when they are asked. */
    @Override
    public Set<Can> can() {
        return EnumSet.of(Can.WRITE, Can.MOVE, Can.COPY_INSIDE, Can.SET_TIME, Can.SPACE, Can.TRASH, Can.FAR);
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

    private Account find(String path) throws IOException {
        accounts.load();
        return accounts.named(top(path));
    }

    private Account account(String path) throws IOException {
        Account a = find(path);
        if (a == null) throw new SourceException(Kind.NOT_FOUND, "There is no account “" + top(path) + "”.");
        accounts.used(a);
        return a;
    }

    private static FileItem item(Account a) {
        return FileItem.folder("/" + a.name, -1);
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) return FileItem.folder("/", -1);
        Account a = find(path);
        if (a == null) return null;
        if (isTop(path)) return FileItem.folder(path, -1);
        accounts.used(a);
        FileItem i = a.branch.stat(rest(path), stop);
        return i == null ? null : new FileItem(path, i.folder, i.link, i.size, i.modified);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        stop.check();
        if (folder.equals("/")) {
            accounts.load();
            for (Account a : accounts.all()) {
                accounts.used(a);
                out.accept(item(a));
            }
            return;
        }
        Account a = account(folder);
        // With the name that was asked for, even if the account has another one by now.
        String top = "/" + top(folder);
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
        Account a = account(path);
        return a.branch.write("/" + top(path), rest(path), size, replace, stop);
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        if (isTop(path)) throw find(path) == null ? onlyAccounts() : new SourceException(Kind.EXISTS, "“" + top(path) + "” is there already.");
        account(path).branch.makeFolder(rest(path), stop);
    }

    /** To another name for an account, this gives its folder that name. Nothing changes at the service. */
    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        Account a = account(from);
        if (isTop(from) && isTop(to) && !to.equals("/")) {
            accounts.rename(a, top(to));
            return;
        }
        if (isTop(from) || isTop(to)) throw onlyAccounts();
        if (account(to) != a) throw new SourceException(Kind.UNSUPPORTED, "“" + top(to) + "” is another account.");
        a.branch.move(rest(from), rest(to), stop);
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        if (isTop(to)) throw onlyAccounts();
        Account a = account(from);
        return !isTop(from) && account(to) == a && a.branch.copyInside(rest(from), rest(to), stop);
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        if (path.equals("/")) throw new SourceException(Kind.DENIED, "“" + name() + "” can't be deleted.");
        Account a = account(path);
        if (isTop(path)) throw new SourceException(Kind.DENIED, "“" + a.name + "” is an account. Sign out in Settings › Cloud storage.");
        a.branch.delete(rest(path), stop);
    }

    @Override
    public String trash(String path, Stop stop) throws IOException {
        Account a = account(path);
        if (isTop(path)) throw new SourceException(Kind.DENIED, "“" + a.name + "” is an account. Sign out in Settings › Cloud storage.");
        String note = a.branch.trash(rest(path), stop);
        return note == null ? null : a.id + " " + note;
    }

    @Override
    public void restore(String note, Stop stop) throws IOException {
        int i = note.indexOf(' ');
        accounts.load();
        Account a = accounts.of(note.substring(0, Math.max(0, i)));
        if (a == null) throw new SourceException(Kind.NOT_FOUND, "The account isn't signed in any more.");
        a.branch.restore(note.substring(i + 1), stop);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        if (isTop(path)) throw onlyAccounts();
        account(path).branch.setTime(rest(path), modified, stop);
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        return path.equals("/") ? null : account(path).branch.space(rest(path), stop);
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
        return to == null ? null : to.equals("/") ? "/" + top(link) : "/" + top(link) + to;
    }

    /** The page of an item on its service's website, or null. */
    public String page(String path, Stop stop) throws IOException {
        return path.equals("/") ? null : account(path).branch.page(rest(path), stop);
    }

    /** Whether the service's own app is the only one that can open this folder, as far as somebody has seen it. */
    boolean sealed(String path) {
        Account a = isTop(path) ? null : of(path);
        return a != null && a.branch.sealed(rest(path));
    }

    /** The account whose folder this is in. Null if there is none, or if they aren't loaded yet. */
    public Account of(String path) {
        return accounts.named(top(path));
    }
}
