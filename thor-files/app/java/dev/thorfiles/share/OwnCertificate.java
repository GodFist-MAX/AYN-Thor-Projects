package dev.thorfiles.share;

import dev.thorfiles.net.Tls;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Date;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.X509ExtendedKeyManager;
import org.bouncycastle.asn1.ASN1Encodable;
import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Encoding;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DEROctetString;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.Extensions;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;

/**
 * The device's own certificate for encrypted sharing. Nobody else vouches for it, so browsers warn once. The fingerprint
 * on the device's screen shows whether it is the right one.
 */
public final class OwnCertificate {
    private static final long DAY = 24L * 60 * 60 * 1000;
    /** Some systems refuse certificates that are good for longer than 825 days. */
    private static final int DAYS = 800;

    private final PrivateKey key;
    private final X509Certificate certificate;
    private final SSLContext context;

    private OwnCertificate(PrivateKey key, X509Certificate certificate) throws GeneralSecurityException {
        this.key = key;
        this.certificate = certificate;
        context = SSLContext.getInstance("TLS");
        context.init(new KeyManager[] {new OnlyKey()}, null, null);
    }

    public static OwnCertificate make(String name) throws IOException {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair = g.generateKeyPair();
            return new OwnCertificate(pair.getPrivate(), sign(pair, name));
        } catch (GeneralSecurityException e) {
            throw new IOException("The certificate for the encryption couldn't be made.", e);
        }
    }

    private static X509Certificate sign(KeyPair pair, String name) throws GeneralSecurityException, IOException {
        AlgorithmIdentifier how = new AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256);
        V3TBSCertificateGenerator g = new V3TBSCertificateGenerator();
        g.setSerialNumber(new ASN1Integer(new BigInteger(120, new SecureRandom()).setBit(119)));
        g.setIssuer(new X500NameBuilder().addRDN(BCStyle.CN, name).build());
        g.setSubject(new X500NameBuilder().addRDN(BCStyle.CN, name).build());
        long now = System.currentTimeMillis();
        // The other device's clock can be behind.
        g.setStartDate(new Time(new Date(now - 2 * DAY)));
        g.setEndDate(new Time(new Date(now + (DAYS - 2) * DAY)));
        g.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.getPublic().getEncoded()));
        g.setSignature(how);
        g.setExtensions(new Extensions(new Extension[] {
            extension(Extension.basicConstraints, true, new BasicConstraints(false)),
            extension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)),
            extension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName(GeneralName.dNSName, "shared.local")))}));
        TBSCertificate body = g.generateTBSCertificate();
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(pair.getPrivate());
        s.update(body.getEncoded(ASN1Encoding.DER));
        ASN1EncodableVector all = new ASN1EncodableVector();
        all.add(body);
        all.add(how);
        all.add(new DERBitString(s.sign()));
        return parse(new DERSequence(all).getEncoded(ASN1Encoding.DER));
    }

    private static Extension extension(ASN1ObjectIdentifier what, boolean must, ASN1Encodable value) throws IOException {
        return new Extension(what, must, new DEROctetString(value.toASN1Primitive().getEncoded(ASN1Encoding.DER)));
    }

    private static X509Certificate parse(byte[] der) throws GeneralSecurityException {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
    }

    /** What {@link #read} makes it from again. It has the private key in it. */
    public String write() throws IOException {
        try {
            Base64.Encoder e = Base64.getEncoder();
            return e.encodeToString(key.getEncoded()) + " " + e.encodeToString(certificate.getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IOException("The certificate for the encryption can't be kept.", e);
        }
    }

    /** Null if it isn't one or is too old, so that a new one has to be made. */
    public static OwnCertificate read(String text) {
        String[] parts = text == null ? new String[0] : text.split(" ");
        if (parts.length != 2) return null;
        try {
            Base64.Decoder d = Base64.getDecoder();
            PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(d.decode(parts[0])));
            X509Certificate c = parse(d.decode(parts[1]));
            c.checkValidity(new Date(System.currentTimeMillis() + 7 * DAY));
            return new OwnCertificate(key, c);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    /** SHA-256 over the certificate, as browsers show it: "3F:0A:…". */
    public String fingerprint() {
        try {
            return Tls.pairs(Tls.sha256(certificate.getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Takes the server's side of TLS on a connection. */
    SSLSocket wrap(Socket raw) throws IOException {
        SSLSocket s = (SSLSocket) context.getSocketFactory().createSocket(raw, raw.getInetAddress().getHostAddress(), raw.getPort(), true);
        s.setUseClientMode(false);
        s.startHandshake();
        return s;
    }

    private final class OnlyKey extends X509ExtendedKeyManager {
        private static final String NAME = "share";

        @Override
        public String[] getClientAliases(String type, Principal[] issuers) {
            return null;
        }

        @Override
        public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) {
            return null;
        }

        @Override
        public String[] getServerAliases(String type, Principal[] issuers) {
            return fits(type) ? new String[] {NAME} : null;
        }

        @Override
        public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
            return fits(type) ? NAME : null;
        }

        @Override
        public String chooseEngineServerAlias(String type, Principal[] issuers, SSLEngine engine) {
            return fits(type) ? NAME : null;
        }

        private boolean fits(String type) {
            return type.startsWith("EC");
        }

        @Override
        public X509Certificate[] getCertificateChain(String name) {
            return NAME.equals(name) ? new X509Certificate[] {certificate} : null;
        }

        @Override
        public PrivateKey getPrivateKey(String name) {
            return NAME.equals(name) ? key : null;
        }
    }
}
