package pt.tecnico.depchain.crypto;

import java.math.BigInteger;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Date;

import javax.security.auth.x500.X500Principal;

public class CertificateAuthority {
    private final KeyPair caKeyPair;

    public CertificateAuthority() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        this.caKeyPair = keyPairGenerator.generateKeyPair();
    }

    public PublicKey getCAPublicKey() {
        return caKeyPair.getPublic();
    }

    public X509Certificate signCertificate(String nodeId, PublicKey nodePublicKey) throws Exception {
        return generateCertificate(nodeId, nodePublicKey, caKeyPair);
    }

    private X509Certificate generateCertificate(String nodeId, PublicKey publicKey, KeyPair caKeyPair) throws Exception {
        // Set certificate details
        X500Principal subject = new X500Principal("CN=" + nodeId);
        X500Principal issuer = new X500Principal("CN=CertificateAuthority");
        BigInteger serialNumber = new BigInteger(64, new SecureRandom());
        Date notBefore = new Date();
        Date notAfter = new Date(System.currentTimeMillis() + 365L * 24 * 60 * 60 * 1000); // 1 year validity

        // Create the certificate
        X509Certificate certificate = generateX509Certificate(subject, issuer, serialNumber, notBefore, notAfter, publicKey, caKeyPair);
        return certificate;
    }

    private X509Certificate generateX509Certificate(X500Principal subject, X500Principal issuer, BigInteger serialNumber,
                                                     Date notBefore, Date notAfter, PublicKey publicKey, KeyPair caKeyPair) throws Exception {
        // Use BouncyCastle or another library to generate the certificate
        // For simplicity, this example assumes you have a library like BouncyCastle installed
        // Replace this with actual certificate generation logic
        throw new UnsupportedOperationException("Certificate generation logic not implemented");
    }
}