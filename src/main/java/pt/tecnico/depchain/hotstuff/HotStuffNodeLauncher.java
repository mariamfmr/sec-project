package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.crypto.CertificateAuthority;

import java.security.KeyPair;
import java.security.cert.X509Certificate;

public class HotStuffNodeLauncher {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java HotStuffNodeLauncher <nodeId> <listenPort>");
            return;
        }

        String nodeId = args[0];
        int port = Integer.parseInt(args[1]);

        // Load membership information
        String csvFile = "src/main/java/pt/tecnico/depchain/membership/membership.csv";
        Membership.loadCsvFile(csvFile);

        // Generate EC key pair for this node
        KeyPair keyPair = CryptoUtils.generateECKeyPair();

        // Request a certificate from the CA
        CertificateAuthority ca = new CertificateAuthority(); // In a real system, this would be centralized
        X509Certificate certificate = ca.signCertificate(nodeId, keyPair.getPublic());

        // Store the certificate in Membership
        Membership.registerCertificate(nodeId, certificate);

        // Build Diffie-Hellman MAC keys for all peers
        Membership.buildDHMacKeys(nodeId, keyPair.getPrivate());

        // Create HotStuffImpl instance for this node
        byte[] macKey = Membership.getMacKey(nodeId);
        HotStuffImpl hotStuff = new HotStuffImpl(nodeId, macKey, keyPair);

        // Start the MainLoop for this node
        MainLoop mainLoop = new MainLoop(hotStuff, port);
        Thread thread = new Thread(mainLoop);
        thread.start();

        // Add a shutdown hook to stop the MainLoop gracefully
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Shutting down node " + nodeId + "...");
            mainLoop.stop();
        }));

        System.out.println("Node " + nodeId + " started on port " + port);
    }
}