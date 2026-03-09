package pt.tecnico.depchain.client;

import pt.tecnico.depchain.membership.Membership;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;

public class ClientMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("Usage: ClientMain <clientId> <localPort> <command>");
            return;
        }

        String clientId = args[0];
        int localPort = Integer.parseInt(args[1]);
        String command = args[2];

        Membership.loadCsvFile("src/main/java/pt/tecnico/depchain/membership/clients.csv", true);
        Membership.loadKeyStore("src/main/java/pt/tecnico/depchain/membership/client_truststore.jks", "changeit");

        PrivateKey sk = Membership.getPrivateKey(clientId);
        PublicKey pk = Membership.getPublicKey(clientId);
        if (sk == null || pk == null) throw new IllegalStateException("Missing client keys for " + clientId);

        try (DepChainClient c = new DepChainClient(clientId, new KeyPair(pk, sk), localPort)) {
            String requestId = c.append(command, 15_000);
            System.out.println("Request committed: " + requestId);
        }
    }
}