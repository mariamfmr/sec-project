package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.security.KeyPair;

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

        // Build Diffie-Hellman MAC keys for all peers
        Membership.buildDHMacKeys(nodeId, keyPair.getPrivate());

        // Create HotStuffImpl instance for this node
        byte[] macKey = Membership.getMacKey(nodeId); // Retrieve this node's MAC key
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