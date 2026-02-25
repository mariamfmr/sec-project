package pt.tecnico.depchain.membership;

import pt.tecnico.depchain.crypto.CryptoUtils;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Base64;
import java.security.PublicKey;
import java.security.KeyPair;

/**
 * Simple CSV loader format (no header):
 * id,host,port,base64_pubkey,base64_mackey
 */
public final class MembershipConfig {

    private MembershipConfig() {}

    public static void loadCsvFile(String path) throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split(",", -1);
                if (parts.length < 5) continue;
                String id = parts[0].trim();
                String b64Pub = parts[3].trim();
                String b64Mac = parts[4].trim();
                byte[] pubBytes = Base64.getDecoder().decode(b64Pub);
                byte[] macBytes = Base64.getDecoder().decode(b64Mac);
                PublicKey pk = CryptoUtils.bytesToPublicKey(pubBytes);
                Membership.register(id, pk, macBytes);
            }
        }
    }

    /**
     * Usage: mvn exec:java -Dexec.mainClass=pt.tecnico.depchain.membership.MembershipConfig -Dexec.args="src/main/java/pt/tecnico/depchain/membership/membership.csv"
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: MembershipConfig <csv_file>");
            return;
        }
        String csvFile = args[0];
        loadCsvFile(csvFile);

        // print loaded members
        System.out.println("Loaded members:");
        for (String id : Membership.getPublicKeyIds()) {
            System.out.println("- " + id);  
        }
    }
}