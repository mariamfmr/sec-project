package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;

public class HotStuffNodeLauncher {
    private static HotStuffImpl hotStuffInstance;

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

        // Load the KeyStore
        String keyStorePath = "src/main/java/pt/tecnico/depchain/membership/truststore.jks";
        String keyStorePassword = "changeit"; 
        Membership.loadKeyStore(keyStorePath, keyStorePassword);

        // Retrieve private key and public key from the KeyStore
        PrivateKey privateKey = Membership.getPrivateKey(nodeId);
        PublicKey publicKey = Membership.getPublicKey(nodeId);

        if (privateKey == null || publicKey == null) {
            throw new IllegalStateException("Private or public key not found for node " + nodeId);
        }

        KeyPair keyPair = new KeyPair(publicKey, privateKey);

        // Build Diffie-Hellman MAC keys for all peers
        Membership.buildDHMacKeys(nodeId, privateKey);

        // Create HotStuffImpl instance for this node
        hotStuffInstance = new HotStuffImpl(nodeId, keyPair);

        // Start the MainLoop for this node
        MainLoop mainLoop = new MainLoop(hotStuffInstance, port);
        Thread thread = new Thread(mainLoop);
        thread.start();

        // Add a shutdown hook to stop the MainLoop gracefully
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Shutting down node " + nodeId + "...");
            mainLoop.stop();
        }));

        System.out.println("Node " + nodeId + " started on port " + port);

        if ("node1".equals(nodeId) && hotStuffInstance.isLeader(hotStuffInstance.getCurRound().get())) {
            new Thread(() -> {
                try {
                    Thread.sleep(5_000); // wait 10 seconds for manual startup of other nodes
                    System.out.println("[BOOTSTRAP] Leader starting initial proposal");
                    hotStuffInstance.preparePhase("Bootstrap command", 5000);
                } catch (Exception e) {
                    System.err.println("Failed to bootstrap: " + e.getMessage());
                    e.printStackTrace();
                }
            }, "bootstrap-thread").start();
        }
    }

    public static HotStuffImpl getHotStuffInstance() {
        return hotStuffInstance;
    }
}