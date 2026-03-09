package pt.tecnico.depchain.crypto;

import pt.tecnico.depchain.membership.Membership;
import threshsig.GroupKey;
import threshsig.KeyShare;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One-shot trusted dealer: generates RSA threshold keys for all replicas
 * and writes them to disk.
 *
 * Run via:  mvn exec:java -Dexec.mainClass=pt.tecnico.depchain.crypto.ThresholdKeyGen
 *                         -Dexec.args=<keyDir>
 *
 * Reads the replica list from membership.csv (same path used by the launcher).
 */
public class ThresholdKeyGen {

    private static final String MEMBERSHIP_PATH = "src/main/java/pt/tecnico/depchain/membership";
    private static final String CSV = MEMBERSHIP_PATH + "/membership.csv";

    public static void main(String[] args) throws Exception {
        String keyDir = args.length > 0 ? args[0] : "src/main/java/pt/tecnico/depchain/keys";

        Membership.loadCsvFile(CSV, false);

        List<String> members = new ArrayList<>(Membership.getReplicaMembersPorts().keySet());
        Collections.sort(members);

        int n = members.size();
        int f = (n - 1) / 3;
        int k = 2 * f + 1; // threshold: minimum shares to combine

        System.out.println("Generating " + k + "-of-" + n + " RSA threshold keys...");

        Object[] keys = ThresholdCrypto.generateKeys(k, n);
        GroupKey groupKey = (GroupKey) keys[0];

        String groupKeyPath = keyDir + "/threshold_group.key";
        ThresholdCrypto.saveGroupKey(groupKey, groupKeyPath);
        System.out.println("Written group key → " + groupKeyPath);

        for (int i = 0; i < n; i++) {
            KeyShare share = (KeyShare) keys[i + 1];
            String sharePath = keyDir + "/threshold_share_" + members.get(i) + ".key";
            ThresholdCrypto.saveKeyShare(share, sharePath);
            System.out.println("Written key share → " + sharePath);
        }

        System.out.println("Done. k=" + k + " n=" + n);
    }
}
