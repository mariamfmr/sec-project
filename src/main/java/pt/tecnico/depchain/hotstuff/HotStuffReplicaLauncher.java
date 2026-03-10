package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;

public class HotStuffReplicaLauncher {
    private static HotStuffImpl hotStuffInstance;
    private static final String KEYS_PATH = "src/main/java/pt/tecnico/depchain/keys";
    private static final String MEMBERSHIP_PATH = "src/main/java/pt/tecnico/depchain/membership";

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java HotStuffReplicaLauncher <replicaId> <listenPort>");
            return;
        }

        String replicaId = args[0];
        int port = Integer.parseInt(args[1]);

        // Load membership information
        String csvFile = MEMBERSHIP_PATH + "/membership.csv";
        Membership.loadCsvFile(csvFile, false);

        String clientsCsvFile = MEMBERSHIP_PATH + "/clients.csv";
        Membership.loadCsvFile(clientsCsvFile, true);

        // Load the KeyStore
        String keyStorePath = KEYS_PATH + "/truststore.jks";
        String keyStorePassword = "changeit"; 
        Membership.loadKeyStore(keyStorePath, keyStorePassword);

        // Load the KeyStore for clients
        String clientKeyStorePath = KEYS_PATH + "/client_truststore.jks";
        Membership.loadKeyStore(clientKeyStorePath, keyStorePassword);

        // Retrieve private key and public key from the KeyStore
        PrivateKey privateKey = Membership.getPrivateKey(replicaId);
        PublicKey publicKey = Membership.getPublicKey(replicaId);

        if (privateKey == null || publicKey == null) {
            throw new IllegalStateException("Private or public key not found for replica " + replicaId);
        }

        KeyPair keyPair = new KeyPair(publicKey, privateKey);

        // Build Diffie-Hellman MAC keys for all peers
        Membership.buildDHMacKeys(replicaId, privateKey);

        // Load threshold signature keys
        String groupKeyPath = KEYS_PATH + "/threshold_group.key";
        Membership.loadThresholdGroupKey(groupKeyPath);
        String shareKeyPath = KEYS_PATH + "/threshold_share_" + replicaId + ".key";
        Membership.loadThresholdKeyShare(replicaId, shareKeyPath);

        // Create HotStuffImpl instance for this replica
        hotStuffInstance = new HotStuffImpl(replicaId, keyPair);

        // Start the MainLoop for this replica
        MainLoop mainLoop = new MainLoop(hotStuffInstance, port);
        Thread thread = new Thread(mainLoop);
        thread.start();

        // Add a shutdown hook to stop the MainLoop gracefully
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Shutting down replica " + replicaId + "...");
            mainLoop.stop();
        }));

        System.out.println("Replica " + replicaId + " started on port " + port);
        /*
        if ("replica1".equals(replicaId) && hotStuffInstance.isLeader(hotStuffInstance.getCurRound().get())) {
            new Thread(() -> {
                try {
                    Thread.sleep(5_000); // wait for other replicas to start
                    System.out.println("[BOOTSTRAP] Leader starting initial proposal");
                    hotStuffInstance.preparePhase("Bootstrap command", 5000);
                } catch (Exception e) {
                    System.err.println("Failed to bootstrap: " + e.getMessage());
                    e.printStackTrace();
                }
            }, "bootstrap-thread").start();
        }
        */
    }

    public static HotStuffImpl getHotStuffInstance() {
        return hotStuffInstance;
    }
}