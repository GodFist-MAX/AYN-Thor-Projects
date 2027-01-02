package dev.thorfiles.net;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * TLS to one server. A certificate counts if Android trusts it and it is for this host, or if the user said yes to this
 * very certificate. Otherwise the handshake ends before anything is sent, and the user is asked.
 */
public final class Tls {
    private final Server server;
    private final String host;
    private final SSLContext context;

    Tls(Server server, String host) throws IOException {
        this.server = server;
        this.host = Wire.plain(host);
        try {
            context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[] {new Judge(platform())}, null);
        } catch (GeneralSecurityException e) {
            throw new IOException("TLS isn't available", e);
        }
    }

    /**
     * Protects an open connection. Connections with the same port number here share their session, which FTP servers
     * ask for so that nobody else can take over a transfer.
     */
    SSLSocket wrap(Socket plain, int port, String... versions) throws IOException {
        SSLSocket s = (SSLSocket) context.getSocketFactory().createSocket(plain, host, port, true);
        try {
            s.setUseClientMode(true);
            s.setEnabledProtocols(versions);
            s.startHandshake();
            return s;
        } catch (IOException e) {
            Wire.quiet(s);
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof Untrusted) throw ((Untrusted) t).question;
            }
            throw e;
        }
    }

    private static X509TrustManager platform() throws GeneralSecurityException {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init((KeyStore) null);
        for (TrustManager m : f.getTrustManagers()) if (m instanceof X509TrustManager) return (X509TrustManager) m;
        throw new GeneralSecurityException("No trust manager");
    }

    public static String sha256(byte[] data) {
        try {
            StringBuilder out = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
                out.append(String.format(Locale.ROOT, "%02X", b & 0xff));
            }
            return out.toString();
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    /** As browsers show it, so that people can compare it. */
    public static String pairs(String hex) {
        return hex.replaceAll("(..)(?!$)", "$1:");
    }

    /** Whether the certificate names this host. The old rule that the owner's common name counts is gone everywhere. */
    static boolean covers(X509Certificate certificate, String host) {
        boolean address = host.indexOf(':') >= 0 || host.matches("[0-9.]+");
        for (String[] name : names(certificate)) {
            if (address ? name[0].equals("ip") && sameAddress(name[1], host)
                    : name[0].equals("dns") && sameName(name[1], host)) return true;
        }
        return false;
    }

    private static List<String[]> names(X509Certificate certificate) {
        List<String[]> out = new ArrayList<>();
        try {
            Collection<List<?>> all = certificate.getSubjectAlternativeNames();
            if (all == null) return out;
            for (List<?> one : all) {
                Integer type = (Integer) one.get(0);
                if (type == 2) out.add(new String[] {"dns", (String) one.get(1)});
                else if (type == 7) out.add(new String[] {"ip", (String) one.get(1)});
            }
        } catch (CertificateParsingException e) {
            out.clear();
        }
        return out;
    }

    private static boolean sameAddress(String a, String b) {
        try {
            return InetAddress.getByName(a).equals(InetAddress.getByName(b));
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean sameName(String pattern, String host) {
        String p = trim(pattern), h = trim(host);
        if (!p.startsWith("*.")) return p.equals(h);
        int dot = h.indexOf('.');
        return dot > 0 && p.indexOf('*', 1) < 0 && p.indexOf('.', 2) > 0 && h.substring(dot).equals(p.substring(1));
    }

    private static String trim(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".") ? n.substring(0, n.length() - 1) : n;
    }

    /** Carries the question through the TLS code, which only lets certificate errors pass. */
    private static final class Untrusted extends CertificateException {
        final Question question;

        Untrusted(Question question) {
            super(question.getMessage());
            this.question = question;
        }
    }

    private final class Judge extends X509ExtendedTrustManager {
        private final X509TrustManager platform;

        Judge(X509TrustManager platform) {
            this.platform = platform;
        }

        private void judge(X509Certificate[] chain, String type) throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("No certificate");
            String print = sha256(chain[0].getEncoded());
            if (print.equals(server.certificate)) return;
            String why = null;
            try {
                platform.checkServerTrusted(chain, type);
                if (!covers(chain[0], host)) why = other(chain[0]);
            } catch (CertificateException e) {
                why = reason(chain[0]);
            }
            if (why == null) return;
            throw new Untrusted(Question.certificate(server, why, pairs(print), print, pairs(server.certificate)));
        }

        private String other(X509Certificate c) {
            StringBuilder names = new StringBuilder();
            for (String[] n : names(c)) {
                if (names.length() > 100) {
                    names.append(", …");
                    break;
                }
                names.append(names.length() == 0 ? "" : ", ").append(n[1]);
            }
            return names.length() == 0 ? "It names no host." : "It is for another host: " + names + ".";
        }

        private String reason(X509Certificate c) {
            DateFormat day = DateFormat.getDateInstance(DateFormat.LONG);
            try {
                c.checkValidity();
            } catch (CertificateExpiredException e) {
                return "It expired on " + day.format(c.getNotAfter()) + ".";
            } catch (CertificateNotYetValidException e) {
                return "It is valid only from " + day.format(c.getNotBefore()) + ".";
            }
            return c.getSubjectX500Principal().equals(c.getIssuerX500Principal())
                ? "The server made it itself." : "Nobody that Android knows has confirmed it.";
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
            judge(chain, type);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type, Socket s) throws CertificateException {
            judge(chain, type);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine e) throws CertificateException {
            judge(chain, type);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
            throw new CertificateException("This is no server");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type, Socket s) throws CertificateException {
            throw new CertificateException("This is no server");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine e) throws CertificateException {
            throw new CertificateException("This is no server");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
