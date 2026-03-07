package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.CryptoUtils;

import java.util.Arrays;
import java.util.List;
import java.security.KeyPair;

public class HotStuffNodeLauncher {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java HotStuffNodeLauncher <nodeId> <listenPort>");
            return;
        }

        String nodeId = args[0];
        int port = Integer.parseInt(args[1]);

        byte[] macKey = "exampleMacKey".getBytes(); // Replace with actual MAC key
        KeyPair keyPair = CryptoUtils.generateECKeyPair(); // Replace with actual key generation logic

        // Create HotStuffImpl instance for the node
        HotStuffImpl hotStuff = new HotStuffImpl(nodeId, macKey, keyPair);

        // Create and start MainLoop for the node
        MainLoop mainLoop = new MainLoop(hotStuff, port);
        Thread thread = new Thread(mainLoop);
        thread.start();

        System.out.println("Started node " + nodeId + " on port " + port);
    }
}