package dev.thorfiles.apk;

import com.android.apksig.ApkVerifier;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.apk.ApkFormatException;
import com.android.apksig.util.DataSink;
import com.android.apksig.util.DataSource;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.LongConsumer;

/** Who signed an app, and whether the signature holds. Android asks the same before it installs or replaces one. */
final class Signature {
    private static final int V2 = 0x7109871a, V3 = 0xf05368c0, V31 = 0x1b93ad61, LARGEST = 32 << 20, FOOT = 24, WITH_V31 = 33;
    private static final String MAGIC = "APK Sig Block 42";

    /** The ones that signed it. Mostly there is just one. */
    final List<X509Certificate> signers;
    /** Keys that the signer had before, which count as the same one. */
    final List<X509Certificate> earlier;
    /** Whether all of the package was read and compared with the signature. */
    final boolean checked;
    /** What is wrong, in a sentence, or null. */
    final String fault;
    /** The same in the words of the checker, or null. */
    final String detail;

    private Signature(List<X509Certificate> signers, List<X509Certificate> earlier, boolean checked, String fault, String detail) {
        this.signers = Collections.unmodifiableList(signers);
        this.earlier = Collections.unmodifiableList(earlier);
        this.checked = checked;
        this.fault = fault;
        this.detail = detail;
    }

    static Signature wrong(String fault, String detail) {
        return new Signature(Collections.emptyList(), Collections.emptyList(), true, fault, detail);
    }

    // The quick look.

    /** Who says to have signed it. That takes no time, and proves nothing yet. */
    static Signature look(ApkFile f, int sdk) throws IOException {
        List<X509Certificate> who = new ArrayList<>();
        try {
            Raw block = block(f);
            for (int id : new int[] {V31, V3, V2}) {
                if (who.isEmpty() && block != null && (id != V31 || sdk >= WITH_V31)) who = signers(find(block, id), id != V2, sdk);
            }
            if (who.isEmpty()) who = old(f);
        } catch (SourceException | CertificateException e) {
            return new Signature(Collections.emptyList(), Collections.emptyList(), false, "Its signature is damaged.", e.getMessage());
        }
        return new Signature(who, Collections.emptyList(), false, who.isEmpty() ? "It isn't signed. Android doesn't install it." : null, null);
    }

    /** The signatures stand between the files and their list. Null if there are none of this kind. */
    private static Raw block(ApkFile f) throws IOException {
        if (f.list < FOOT + 8) return null;
        Raw foot = new Raw(f.read(f.list - FOOT, FOOT));
        if (!foot.text(8, MAGIC.length(), StandardCharsets.US_ASCII).equals(MAGIC)) return null;
        long size = foot.i64(0);
        if (size < FOOT || size > f.list - 8 || size > LARGEST) throw Raw.damaged();
        return new Raw(f.read(f.list - size, (int) size - FOOT));
    }

    private static Raw find(Raw block, int id) throws SourceException {
        for (long at = 0; at + 12 <= block.size(); ) {
            long n = block.i64(at);
            if (n < 4 || n > block.size() - at - 8) throw Raw.damaged();
            if (block.i32(at + 8) == id) return block.piece(at + 12, n - 4);
            at += 8 + n;
        }
        return null;
    }

    /** What a length in front of it says. */
    private static Raw led(Raw r, long at) throws SourceException {
        return r.piece(at + 4, r.u32(at));
    }

    private static List<X509Certificate> signers(Raw value, boolean v3, int sdk) throws SourceException, CertificateException {
        List<X509Certificate> who = new ArrayList<>();
        if (value == null) return who;
        Raw all = led(value, 0);
        for (long at = 0; at < all.size(); ) {
            Raw signer = led(all, at);
            at += 4 + signer.size();
            Raw data = led(signer, 0);
            if (v3 && (signer.u32(4 + data.size()) > sdk || signer.u32(8 + data.size()) < sdk)) continue;
            Raw certificates = led(data, 4 + led(data, 0).size());
            if (certificates.size() > 0) who.addAll(read(led(certificates, 0).bytes()));
        }
        return who;
    }

    /** As in every .jar: a file for each signer. */
    private static List<X509Certificate> old(ApkFile f) throws IOException, CertificateException {
        List<X509Certificate> who = new ArrayList<>();
        for (String name : f.names()) {
            if (!name.toUpperCase(Locale.ROOT).matches("META-INF/[^/]+\\.(RSA|DSA|EC)")) continue;
            List<X509Certificate> chain = read(f.file(name, 1 << 20));
            if (!chain.isEmpty()) who.add(chain.get(0));
        }
        return who;
    }

    private static List<X509Certificate> read(byte[] b) throws CertificateException {
        List<X509Certificate> all = new ArrayList<>();
        for (Certificate c : CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(b))) all.add((X509Certificate) c);
        return all;
    }

    // The whole check.

    /** Reads all of the package and says whether Android will take it. Tells how many bytes it has read, which can be more than there are. */
    static Signature check(ApkFile f, int sdk, LongConsumer way) throws IOException {
        ApkVerifier.Result r;
        Way w = new Way(way);
        try {
            r = new ApkVerifier.Builder(new All(f, 0, f.size, w)).setMinCheckedPlatformVersion(sdk).build().verify();
        } catch (ApkFormatException | NoSuchAlgorithmException | IOException | RuntimeException | OutOfMemoryError e) {
            // The library says in many ways what it doesn't like about the package. A fault in reading it is something else.
            if (w.fault != null) throw w.fault;
            return wrong("Its signature can't be checked. Android won't install it.", e.getMessage());
        }
        if (!r.isVerified()) {
            ApkVerifier.IssueWithParams first = r.getAllErrors().isEmpty() ? null : r.getAllErrors().get(0);
            boolean old = first != null && first.getIssue() == ApkVerifier.Issue.MIN_SIG_SCHEME_FOR_TARGET_SDK_NOT_MET;
            return wrong(look(f, sdk).signers.isEmpty() ? "It isn't signed. Android doesn't install it."
                    : old ? "It is only signed in the old way. Android doesn't take that from apps made for Android 11 or newer."
                    : "It was changed after it was signed, or damaged. Android won't install it.", first == null ? null : first.toString());
        }
        SigningCertificateLineage l = r.getSigningCertificateLineage();
        List<X509Certificate> before = new ArrayList<>();
        if (l != null) {
            for (X509Certificate c : l.getCertificatesInLineage()) {
                if (!r.getSignerCertificates().contains(c) && l.getSignerCapabilities(c).hasInstalledData()) before.add(c);
            }
        }
        return new Signature(r.getSignerCertificates(), before, true, null, null);
    }

    /** How far the library is, and what stopped it from reading on, or null. */
    private static final class Way {
        private final LongConsumer to;
        private long done;
        private IOException fault;

        Way(LongConsumer to) {
            this.to = to;
        }
    }

    /** The package as the library wants to read it. */
    private static final class All implements DataSource {
        private static final int PIECE = 1 << 20;
        private final ApkFile f;
        private final long from, size;
        private final Way way;

        All(ApkFile f, long from, long size, Way way) {
            this.f = f;
            this.from = from;
            this.size = size;
            this.way = way;
        }

        @Override
        public long size() {
            return size;
        }

        private void inside(long offset, long n) {
            if (offset < 0 || n < 0 || offset > size - n) throw new IndexOutOfBoundsException();
        }

        @Override
        public void feed(long offset, long n, DataSink to) throws IOException {
            inside(offset, n);
            for (long at = 0; at < n; ) {
                byte[] b = read(offset + at, (int) Math.min(PIECE, n - at));
                to.consume(b, 0, b.length);
                at += b.length;
            }
        }

        private byte[] read(long offset, int n) throws IOException {
            try {
                byte[] b = f.read(from + offset, n);
                way.done += n;
                if (n > 0 && way.to != null) way.to.accept(way.done);
                return b;
            } catch (IOException e) {
                way.fault = e;
                throw e;
            }
        }

        @Override
        public ByteBuffer getByteBuffer(long offset, int n) throws IOException {
            inside(offset, n);
            return ByteBuffer.wrap(read(offset, n));
        }

        @Override
        public void copyTo(long offset, int n, ByteBuffer to) throws IOException {
            to.put(getByteBuffer(offset, n));
        }

        @Override
        public DataSource slice(long offset, long n) {
            inside(offset, n);
            return new All(f, from + offset, n, way);
        }
    }

    // What it says.

    /** Whether an app that these certificates stand for can be replaced by this one. */
    boolean follows(List<X509Certificate> installed) {
        if (installed.isEmpty() || signers.isEmpty()) return false;
        if (signers.containsAll(installed) && installed.containsAll(signers)) return true;
        return installed.size() == 1 && earlier.contains(installed.get(0));
    }

    /** As people compare it: pairs of digits with colons. */
    static String sum(X509Certificate c) {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(c.getEncoded())) b.append(b.length() == 0 ? "" : ":").append(String.format(Locale.ROOT, "%02X", x));
            return b.toString();
        } catch (NoSuchAlgorithmException | CertificateException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whom the certificate names. Anybody can write anything there. */
    static String owner(X509Certificate c) {
        String all = c.getSubjectX500Principal().getName(), company = field(all, "O"), name = field(all, "CN");
        if (company != null && name != null && !company.equals(name)) return Looks.plain(name + ", " + company);
        return Looks.plain(company != null ? company : name != null ? name : all);
    }

    /** Made by the tools for trying apps out. */
    static boolean debug(X509Certificate c) {
        return "Android Debug".equals(field(c.getSubjectX500Principal().getName(), "CN"));
    }

    /** One field of a name such as "CN=Example,O=Example\\, Inc.,C=DE". */
    private static String field(String all, String key) {
        int at = 0;
        while (at < all.length()) {
            int is = all.indexOf('=', at);
            if (is < 0) return null;
            StringBuilder b = new StringBuilder();
            int i = is + 1;
            for (; i < all.length() && all.charAt(i) != ',' && all.charAt(i) != '+'; i++) {
                if (all.charAt(i) == '\\' && i + 1 < all.length()) i++;
                b.append(all.charAt(i));
            }
            if (all.substring(at, is).trim().equals(key)) return b.toString();
            at = i + 1;
        }
        return null;
    }
}
