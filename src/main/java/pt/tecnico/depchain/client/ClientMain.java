package pt.tecnico.depchain.client;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Scanner;
import pt.tecnico.depchain.membership.Membership;

/**
 * ClientMain is the entry point for the client application. 
 * It initializes the client, connects to a replica, and allows the user to send commands.
 */
public class ClientMain {
    private static final String MEMBERSHIP_PATH = "src/main/java/pt/tecnico/depchain/membership/";
    private static final String KEYS_PATH = "src/main/java/pt/tecnico/depchain/keys/";

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: ClientMain <clientId>");
            return;
        }

        String clientId = args[0];

        // Load membership and keys
        Membership.loadCsvFile(MEMBERSHIP_PATH + "clients.csv", true);
        Membership.loadCsvFile(MEMBERSHIP_PATH + "membership.csv", false);
        Membership.loadKeyStore(KEYS_PATH + "client_truststore.jks", "changeit");
        Membership.loadKeyStore(KEYS_PATH + "truststore.jks", "changeit");

        PrivateKey sk = Membership.getPrivateKey(clientId);
        PublicKey pk = Membership.getPublicKey(clientId);
        if (sk == null || pk == null) throw new IllegalStateException("Missing client keys for " + clientId);

        // Build DH MAC keys for client-replica communication
        Membership.buildDHClientKeys(clientId, sk);

        try (DepChainClient client = new DepChainClient(clientId, new KeyPair(pk, sk));
            Scanner scanner = new Scanner(System.in)) {
            client.listenForReplies();

            System.out.println("[Client] Client initialized. Enter commands to send to the blockchain (type 'exit' to quit):");

            while (true) {
                System.out.print("> ");
                String command = scanner.nextLine().trim();

                if (command.equalsIgnoreCase("exit")) {
                    System.out.println("[Client] Exiting client...");
                    break;
                }

                if (command.isEmpty()) {
                    System.out.println("[Client] Command cannot be empty. Please try again.");
                    continue;
                }

                try {
                    String requestId = client.append(command, 15_000);
                    System.out.println("[Client] Request committed: " + requestId);
                } catch (Exception e) {
                    System.err.println("[Client] Error sending command: " + e.getMessage());
                }
            }
        }
    }
}