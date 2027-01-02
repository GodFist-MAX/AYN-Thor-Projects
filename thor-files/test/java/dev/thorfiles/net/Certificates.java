package dev.thorfiles.net;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Date;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Encoding;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DEROctetString;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.Extensions;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;

/** A certificate with a key made for one test, so that no key lies in the repository. */
final class Certificates {
    static final long DAY = 24L * 60 * 60 * 1000;
    static final char[] PASSWORD = "test".toCharArray();

    final KeyPair pair;
    final X500Name owner;
    final X509Certificate certificate;
    private final Certificates issuer;

    /**
     * @param issuer null if it vouches for itself
     * @param names hosts, and addresses after an "ip:"
     */
    Certificates(Certificates issuer, String owner, long from, long to, String... names) throws GeneralSecurityException, IOException {
        this.issuer = issuer;
        this.owner = new X500NameBuilder().addRDN(BCStyle.CN, owner).build();
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        pair = g.generateKeyPair();
        AlgorithmIdentifier how = new AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256);
        V3TBSCertificateGenerator v3 = new V3TBSCertificateGenerator();
        v3.setSerialNumber(new ASN1Integer(BigInteger.valueOf(System.nanoTime())));
        v3.setIssuer(issuer == null ? this.owner : issuer.owner);
        v3.setSubject(this.owner);
        v3.setStartDate(new Time(new Date(from)));
        v3.setEndDate(new Time(new Date(to)));
        v3.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.getPublic().getEncoded()));
        v3.setSignature(how);
        GeneralName[] all = new GeneralName[names.length];
        for (int i = 0; i < all.length; i++) {
            boolean address = names[i].startsWith("ip:");
            all[i] = new GeneralName(address ? GeneralName.iPAddress : GeneralName.dNSName, address ? names[i].substring(3) : names[i]);
        }
        Extension who = new Extension(Extension.subjectAlternativeName, false, new DEROctetString(new GeneralNames(all)));
        Extension authority = new Extension(Extension.basicConstraints, true, new DEROctetString(new BasicConstraints(names.length == 0)));
        v3.setExtensions(new Extensions(names.length == 0 ? new Extension[] {authority} : new Extension[] {authority, who}));
        TBSCertificate body = v3.generateTBSCertificate();
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(issuer == null ? pair.getPrivate() : issuer.pair.getPrivate());
        s.update(body.getEncoded(ASN1Encoding.DER));
        ASN1EncodableVector parts = new ASN1EncodableVector();
        parts.add(body);
        parts.add(how);
        parts.add(new DERBitString(s.sign()));
        certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(
            new ByteArrayInputStream(new DERSequence(parts).getEncoded(ASN1Encoding.DER)));
    }

    String print() throws GeneralSecurityException {
        return Tls.sha256(certificate.getEncoded());
    }

    /** What a server with this certificate needs. */
    SSLContext context() throws GeneralSecurityException, IOException {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        keys.load(null, null);
        keys.setKeyEntry("server", pair.getPrivate(), PASSWORD,
            issuer == null ? new Certificate[] {certificate} : new Certificate[] {certificate, issuer.certificate});
        KeyManagerFactory f = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        f.init(keys, PASSWORD);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(f.getKeyManagers(), null, null);
        return context;
    }
}
