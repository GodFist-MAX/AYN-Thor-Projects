package dev.grokbuild.coronamon;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.webkit.MimeTypeMap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The Mac's shared folders as "Mac" in Android's Files app and every app's file picker, while the Thor is plugged
 * into the Mac. macfiles.py serves them there; adb reverse brings it to 127.0.0.1 here, and each request carries the
 * token the watcher hands over with its relay on every plug-in (Bridge "relay"). Document ids are "mac:" and the path
 * on the Mac from the shared folder down ("mac:Downloads/clip.mp4"); "mac:" itself lists the shared folders.
 */
public final class MacFiles extends DocumentsProvider {
    static final String AUTHORITY = "dev.grokbuild.coronamon.macfiles";
    static final String ROOT = "mac";
    private static final String TOP = "mac:";
    private static final int FILES_PORT = 24251;
    private static final int CHUNK = 1 << 20;
    private static final String[] ROOT_COLUMNS = {Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON,
            Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID};
    private static final String[] DOC_COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS};

    private static volatile long checkedAt;
    private static volatile boolean answering;
    private static volatile String macName = "";
    private static Handler io;

    private interface Request<T> {
        T run() throws IOException;
    }

    // ---- the link ----

    /** The watcher's relay call on a fresh plug-in: the relay's port and token (Acp), and the file server's port. */
    static JSONObject relay(Context ctx, String port, String files, String token) {
        JSONObject r = Acp.setRelay(ctx, port, token);
        if (!r.optBoolean("ok")) return r;
        int f;
        try {
            f = Integer.parseInt(String.valueOf(files).trim());
        } catch (NumberFormatException e) {
            f = FILES_PORT;
        }
        ctx.getSharedPreferences("relay", Context.MODE_PRIVATE).edit().putInt("files", f > 0 ? f : FILES_PORT).apply();
        checkedAt = 0;
        new Handler(Looper.getMainLooper()).post(() -> {
            PetService s = PetService.instance;
            if (s != null) s.macPlugged();
        });
        return r;
    }

    /** Whether the Mac's file server answers, asked at most every few seconds. Never call it on the main thread. */
    static boolean answering(Context ctx) {
        long now = System.currentTimeMillis();
        if (now - checkedAt < (answering ? 15_000 : 4_000)) return answering;
        boolean ok = false;
        if (plugged(ctx)) {
            try {
                macName = get(ctx, "/list", "", 2000).optString("mac");
                ok = true;
            } catch (IOException e) {
                Log.i("mac files: the Mac isn't answering (" + e.getMessage() + ")");
            }
        }
        answering = ok;
        checkedAt = System.currentTimeMillis();
        return ok;
    }

    /** Files and pickers ask for the roots again: the Mac comes or goes. */
    static void changed(Context ctx) {
        checkedAt = 0;
        ctx.getContentResolver().notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null);
    }

    /** Opens Android's Files app on the Mac. */
    static Intent browseIntent() {
        return new Intent(Intent.ACTION_VIEW)
                .setDataAndType(DocumentsContract.buildRootUri(AUTHORITY, ROOT), Root.MIME_TYPE_ITEM)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /**
     * coro macfiles: the provider used through Android's document APIs, as the Files app uses it (the shell may not
     * open documents, but Coronamon may open his own). path is from the shared folder down.
     */
    static JSONObject forBridge(Context ctx, String op, String path, String name, String text) throws Exception {
        // The bridge runs for the shell, which documents refuse; these calls are Coronamon's own.
        long caller = android.os.Binder.clearCallingIdentity();
        try {
            return asSelf(ctx, op, path, name, text);
        } finally {
            android.os.Binder.restoreCallingIdentity(caller);
        }
    }

    private static JSONObject asSelf(Context ctx, String op, String path, String name, String text) throws Exception {
        android.content.ContentResolver cr = ctx.getContentResolver();
        android.net.Uri doc = DocumentsContract.buildDocumentUri(AUTHORITY, TOP + (path == null ? "" : path));
        switch (op == null ? "" : op) {
            case "roots": {
                JSONArray out = new JSONArray();
                try (Cursor c = cr.query(DocumentsContract.buildRootsUri(AUTHORITY), null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        out.put(Util.obj("title", c.getString(c.getColumnIndexOrThrow(Root.COLUMN_TITLE)),
                                "summary", c.getString(c.getColumnIndexOrThrow(Root.COLUMN_SUMMARY))));
                    }
                }
                return Util.obj("ok", true, "roots", out);
            }
            case "ls": {
                JSONArray out = new JSONArray();
                try (Cursor c = cr.query(DocumentsContract.buildChildDocumentsUri(AUTHORITY, DocumentsContract.getDocumentId(doc)), null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        out.put(Util.obj("name", c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)),
                                "mime", c.getString(c.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)),
                                "size", c.getLong(c.getColumnIndexOrThrow(Document.COLUMN_SIZE)),
                                "flags", c.getInt(c.getColumnIndexOrThrow(Document.COLUMN_FLAGS))));
                    }
                }
                return Util.obj("ok", true, "items", out);
            }
            case "read": {
                long t0 = android.os.SystemClock.elapsedRealtime(), n = 0;
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                try (ParcelFileDescriptor pfd = cr.openFileDescriptor(doc, "r");
                     InputStream in = new FileInputStream(pfd.getFileDescriptor())) {
                    byte[] b = new byte[256 * 1024];
                    int k;
                    while ((k = in.read(b)) > 0) {
                        md.update(b, 0, k);
                        n += k;
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte x : md.digest()) hex.append(String.format(Locale.ROOT, "%02x", x));
                return Util.obj("ok", true, "bytes", n, "sha256", hex.toString(), "ms", android.os.SystemClock.elapsedRealtime() - t0);
            }
            case "write": {
                android.net.Uri made = DocumentsContract.createDocument(cr, doc, "text/plain", name);
                if (made == null) throw new IOException("the Mac didn't make the file");
                try (ParcelFileDescriptor pfd = cr.openFileDescriptor(made, "w");
                     java.io.FileOutputStream out = new java.io.FileOutputStream(pfd.getFileDescriptor())) {
                    out.write(String.valueOf(text).getBytes(StandardCharsets.UTF_8));
                }
                return Util.obj("ok", true, "id", DocumentsContract.getDocumentId(made));
            }
            case "rename": {
                android.net.Uri renamed = DocumentsContract.renameDocument(cr, doc, name);
                return Util.obj("ok", true, "id", renamed == null ? null : DocumentsContract.getDocumentId(renamed));
            }
            case "delete":
                return Util.obj("ok", DocumentsContract.deleteDocument(cr, doc));
            default:
                throw new IllegalArgumentException("roots, ls, read, write, rename or delete");
        }
    }

    /** On a computer with USB debugging, from the sticky USB_STATE broadcast; true when Android won't say. */
    private static boolean plugged(Context ctx) {
        Intent i = ctx.registerReceiver(null, new IntentFilter("android.hardware.usb.action.USB_STATE"));
        return i == null || (i.getBooleanExtra("connected", false) && i.getBooleanExtra("adb", false));
    }

    private static synchronized Handler io() {
        if (io == null) {
            HandlerThread t = new HandlerThread("mac-files");
            t.start();
            io = new Handler(t.getLooper());
        }
        return io;
    }

    // ---- requests to macfiles.py ----

    private static HttpURLConnection open(Context ctx, String method, String path, String rel, String more, int timeout)
            throws IOException {
        android.content.SharedPreferences p = ctx.getSharedPreferences("relay", Context.MODE_PRIVATE);
        String token = p.getString("token", null);
        if (token == null) throw new IOException("the Mac hasn't connected yet");
        String q = "p=" + URLEncoder.encode(rel, "UTF-8") + (more == null ? "" : "&" + more);
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + p.getInt("files", FILES_PORT) + path + "?" + q)
                .openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(Math.min(timeout, 3000));
        c.setReadTimeout(timeout);
        c.setUseCaches(false);
        c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    /** The answer's JSON; an error becomes an exception with the Mac's own words (FileNotFoundException for 404). */
    private static JSONObject answer(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        String body;
        try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
            body = in == null ? "" : new String(Util.readAll(in), StandardCharsets.UTF_8);
        }
        JSONObject o = Util.parse(body);
        if (code >= 400) {
            String msg = o.optString("error", "the Mac answered " + code);
            throw code == 404 ? new FileNotFoundException(msg) : new IOException(msg);
        }
        return o;
    }

    private static JSONObject get(Context ctx, String path, String rel, int timeout) throws IOException {
        return answer(open(ctx, "GET", path, rel, null, timeout));
    }

    private static JSONObject post(Context ctx, String path, String rel, String more) throws IOException {
        HttpURLConnection c = open(ctx, "POST", path, rel, more, 30_000);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(0);
        c.getOutputStream().close();
        return answer(c);
    }

    private static <T> T ask(Request<T> r) throws FileNotFoundException {
        try {
            return r.run();
        } catch (FileNotFoundException e) {
            throw e;
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    // ---- ids and rows ----

    private static String rel(String documentId) throws FileNotFoundException {
        if (documentId == null || !documentId.startsWith(TOP)) throw new FileNotFoundException("not one of the Mac's files: " + documentId);
        return documentId.substring(TOP.length());
    }

    private static String parentRel(String rel) {
        int s = rel.lastIndexOf('/');
        return s < 0 ? "" : rel.substring(0, s);
    }

    private static String child(String rel, String name) {
        return TOP + (rel.isEmpty() ? name : rel + "/" + name);
    }

    /** A name the Mac takes: no slashes, and no leading dot (hidden files stay off the Thor). */
    private static String clean(String name) {
        String n = name == null ? "" : name.replace('/', '_').replace('\0', '_').trim();
        if (n.startsWith(".")) n = "_" + n.substring(1);
        return n.isEmpty() ? "Untitled" : n;
    }

    private static String mime(String name) {
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return type == null ? "application/octet-stream" : type;
    }

    private static void row(MatrixCursor c, String id, JSONObject it, boolean shared) {
        boolean dir = it.optBoolean("dir"), w = it.optBoolean("w");
        String name = it.optString("name");
        int flags = 0;
        if (w) flags |= dir ? Document.FLAG_DIR_SUPPORTS_CREATE : Document.FLAG_SUPPORTS_WRITE;
        if (w && !shared) flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME;
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, id)
                .add(Document.COLUMN_DISPLAY_NAME, name)
                .add(Document.COLUMN_MIME_TYPE, dir ? Document.MIME_TYPE_DIR : mime(name))
                .add(Document.COLUMN_SIZE, dir ? null : it.optLong("size"))
                .add(Document.COLUMN_LAST_MODIFIED, it.optLong("mtime"))
                .add(Document.COLUMN_FLAGS, flags);
    }

    private void changedChildren(String parentDocumentId) {
        getContext().getContentResolver().notifyChange(DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId), null);
    }

    // ---- DocumentsProvider ----

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor queryRoots(String[] projection) {
        Context ctx = getContext();
        MatrixCursor c = new MatrixCursor(projection != null ? projection : ROOT_COLUMNS);
        c.setNotificationUri(ctx.getContentResolver(), DocumentsContract.buildRootsUri(AUTHORITY));
        if (new Settings(ctx).macFiles() && answering(ctx)) {
            c.newRow().add(Root.COLUMN_ROOT_ID, ROOT)
                    .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_IS_CHILD)
                    .add(Root.COLUMN_ICON, R.drawable.ic_mac)
                    .add(Root.COLUMN_TITLE, "Mac")
                    .add(Root.COLUMN_SUMMARY, macName.isEmpty() ? "Over the USB cable" : macName)
                    .add(Root.COLUMN_DOCUMENT_ID, TOP);
        }
        return c;
    }

    @Override
    public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        String rel = rel(documentId);
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        if (rel.isEmpty()) {
            c.newRow().add(Document.COLUMN_DOCUMENT_ID, TOP).add(Document.COLUMN_DISPLAY_NAME, "Mac")
                    .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_FLAGS, 0);
        } else {
            row(c, documentId, ask(() -> get(getContext(), "/stat", rel, 15_000)), rel.indexOf('/') < 0);
        }
        return c;
    }

    @Override
    public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        String rel = rel(parentDocumentId);
        JSONObject o = ask(() -> get(getContext(), "/list", rel, 30_000));
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        c.setNotificationUri(getContext().getContentResolver(), DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId));
        JSONArray items = o.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it != null) row(c, child(rel, it.optString("name")), it, rel.isEmpty());
        }
        return c;
    }

    @Override
    public boolean isChildDocument(String parentDocumentId, String documentId) {
        if (documentId == null || documentId.equals(parentDocumentId)) return false;
        return documentId.startsWith(TOP.equals(parentDocumentId) ? TOP : parentDocumentId + "/");
    }

    @Override
    public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        String rel = rel(documentId);
        Context ctx = getContext();
        if (rel.indexOf('/') < 0) throw new FileNotFoundException("that's one of the Mac's folders");
        if ("r".equals(mode)) {
            JSONObject st = ask(() -> get(ctx, "/stat", rel, 15_000));
            if (st.optBoolean("dir")) throw new FileNotFoundException("that's a folder");
            try {
                return ctx.getSystemService(StorageManager.class).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,
                        new Reader(ctx, rel, st.optLong("size")), io());
            } catch (IOException e) {
                throw new FileNotFoundException(e.getMessage());
            }
        }
        if ("w".equals(mode) || "wt".equals(mode)) return writer(ctx, rel);
        throw new FileNotFoundException("the Mac's files open to read, or to write from the start, not \"" + mode + "\"");
    }

    @Override
    public String createDocument(String parentDocumentId, String mimeType, String displayName) throws FileNotFoundException {
        String parent = rel(parentDocumentId);
        if (parent.isEmpty()) throw new FileNotFoundException("new files go inside one of the Mac's folders");
        boolean dir = Document.MIME_TYPE_DIR.equals(mimeType);
        String name = clean(displayName);
        if (!dir && name.indexOf('.') < 0) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
            if (ext != null) name += "." + ext;
        }
        int dot = dir ? -1 : name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        Context ctx = getContext();
        for (int i = 0; i < 100; i++) {
            String rel = parent + "/" + (i == 0 ? name : stem + " (" + i + ")" + ext);
            try {
                get(ctx, "/stat", rel, 15_000);
                continue;
            } catch (FileNotFoundException free) {
                // nothing has that name yet
            } catch (IOException e) {
                throw new FileNotFoundException(e.getMessage());
            }
            ask(() -> dir ? post(ctx, "/mkdir", rel, null) : putEmpty(ctx, rel));
            changedChildren(parentDocumentId);
            return TOP + rel;
        }
        throw new FileNotFoundException("the Mac's folder already has too many files called " + name);
    }

    @Override
    public void deleteDocument(String documentId) throws FileNotFoundException {
        String rel = rel(documentId);
        ask(() -> post(getContext(), "/trash", rel, null));
        changedChildren(TOP + parentRel(rel));
    }

    @Override
    public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        String rel = rel(documentId), name = clean(displayName);
        ask(() -> post(getContext(), "/rename", rel, "to=" + URLEncoder.encode(name, "UTF-8")));
        String parent = parentRel(rel);
        changedChildren(TOP + parent);
        return child(parent, name);
    }

    private static JSONObject putEmpty(Context ctx, String rel) throws IOException {
        HttpURLConnection c = open(ctx, "PUT", "/file", rel, null, 30_000);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(0);
        c.getOutputStream().close();
        return answer(c);
    }

    /**
     * Writing to the Mac: the app writes into a pipe, and a thread streams what comes out of it to macfiles.py. A
     * failure closes the pipe with the Mac's words, which the app sees when it checks (Files' copy does).
     */
    private ParcelFileDescriptor writer(Context ctx, String rel) throws FileNotFoundException {
        ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createReliablePipe();
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
        ParcelFileDescriptor read = pipe[0];
        new Thread(() -> {
            String error = null;
            try {
                HttpURLConnection c = open(ctx, "PUT", "/file", rel, null, 120_000);
                c.setDoOutput(true);
                c.setChunkedStreamingMode(64 * 1024);
                c.setRequestProperty("Content-Type", "application/octet-stream");
                InputStream in = new FileInputStream(read.getFileDescriptor());
                try (OutputStream out = c.getOutputStream()) {
                    byte[] b = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
                answer(c);
            } catch (IOException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                Log.w("mac files: writing " + rel + ": " + error);
            }
            try {
                if (error == null) read.close();
                else read.closeWithError(error);
            } catch (IOException ignored) {
            }
            changedChildren(TOP + parentRel(rel));
        }, "mac-files-write").start();
        return pipe[1];
    }

    /** Reading from the Mac: a seekable descriptor, filled a megabyte at a time with ranged requests. */
    private static final class Reader extends ProxyFileDescriptorCallback {
        private final Context ctx;
        private final String rel;
        private final long size;
        private byte[] buf = new byte[0];
        private long at = -1;

        Reader(Context ctx, String rel, long size) {
            this.ctx = ctx;
            this.rel = rel;
            this.size = size;
        }

        @Override
        public long onGetSize() {
            return size;
        }

        @Override
        public int onRead(long offset, int length, byte[] data) throws ErrnoException {
            int n = 0;
            while (n < length && offset + n < size) {
                long pos = offset + n;
                if (at < 0 || pos < at || pos >= at + buf.length) fill(pos);
                int take = (int) Math.min(length - n, at + buf.length - pos);
                System.arraycopy(buf, (int) (pos - at), data, n, take);
                n += take;
            }
            return n;
        }

        private void fill(long pos) throws ErrnoException {
            try {
                HttpURLConnection c = open(ctx, "GET", "/file", rel, null, 30_000);
                c.setRequestProperty("Range", "bytes=" + pos + "-" + (Math.min(size, pos + CHUNK) - 1));
                if (c.getResponseCode() != 206) {
                    answer(c);
                    throw new IOException("the Mac didn't send that part of the file");
                }
                byte[] b;
                try (InputStream in = c.getInputStream()) {
                    b = Util.readAll(in);
                }
                if (b.length == 0) throw new IOException("the file got shorter on the Mac");
                buf = b;
                at = pos;
            } catch (IOException e) {
                Log.w("mac files: reading " + rel + ": " + e.getMessage());
                throw new ErrnoException("read", OsConstants.EIO);
            }
        }

        @Override
        public void onRelease() {
            buf = new byte[0];
            at = -1;
        }
    }
}
