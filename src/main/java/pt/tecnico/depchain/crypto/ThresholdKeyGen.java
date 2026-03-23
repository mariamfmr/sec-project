package pt.tecnico.depchain.crypto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.membership.Config;
import threshsig.GroupKey;
import threshsig.KeyShare;

/**
 * Generates RSA threshold keys for all replicas and writes them to disk.
 * Reads the replica list from membership.csv.
 */
public class ThresholdKeyGen {

    public static void main(String[] args) throws Exception {
        Membership.loadCsvFile(Config.getMembershipCsv(), false);

        List<String> members = new ArrayList<>(Membership.getReplicaMembersPorts().keySet());
        Collections.sort(members);

        int n = members.size();
        int f = (n - 1) / 3;
        int k = 2 * f + 1;  // threshold: minimum shares to combine

        System.out.println("Generating " + k + "-of-" + n + " RSA threshold keys...");

        Object[] keys = ThresholdCrypto.generateKeys(k, n);
        GroupKey groupKey = (GroupKey)keys[0];

        ThresholdCrypto.saveGroupKey(groupKey, Config.getThresholdGroupKeyPath());
        System.out.println("Written group key → " + Config.getThresholdGroupKeyPath());

        for (int i = 0; i < n; i++) {
            KeyShare share = (KeyShare)keys[i + 1];
            ThresholdCrypto.saveKeyShare(share, Config.getThresholdShareKeyPath(members.get(i)));
            System.out.println("Written key share → " + Config.getThresholdShareKeyPath(members.get(i)));
        }

        System.out.println("Done. k=" + k + " n=" + n);
    }
}
