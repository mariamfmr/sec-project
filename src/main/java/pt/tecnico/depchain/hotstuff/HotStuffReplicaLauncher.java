package pt.tecnico.depchain.hotstuff;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import pt.tecnico.depchain.membership.Config;
import pt.tecnico.depchain.membership.Membership;

/**
 * Launcher class for initializing and starting a HotStuff replica instance
 */
public class HotStuffReplicaLauncher {
    private static HotStuffImpl hotStuffInstance;

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java HotStuffReplicaLauncher <replicaId> <listenPort>");
            return;
        }

        String replicaId = args[0];
        int port = Integer.parseInt(args[1]);

        // Load membership information
        Membership.loadCsvFile(Config.getMembershipCsv(), false);

        // Load clients information
        Membership.loadCsvFile(Config.getClientsCsv(), true);

        // Load the KeyStore for replicas
        Membership.loadKeyStore(Config.getKeysTruststorePath(), Config.getKeyTruststorePassword());

        // Load the KeyStore for clients
        Membership.loadKeyStore(Config.getKeysClientTruststorePath(), Config.getKeyTruststorePassword());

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
        Membership.loadThresholdGroupKey(Config.getThresholdGroupKeyPath());
        Membership.loadThresholdKeyShare(replicaId, Config.getThresholdShareKeyPath(replicaId));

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
    }

    public static HotStuffImpl getHotStuffInstance() { return hotStuffInstance; }
}