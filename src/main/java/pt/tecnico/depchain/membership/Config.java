package pt.tecnico.depchain.membership;

import java.nio.file.Path;

/**
 * Provides configuration paths and constants for the DepChain system.
 */
public class Config {
    private static final String MEMBERSHIP_PATH = "src/main/java/pt/tecnico/depchain/membership/";
    private static final String MEMBERSHIP_CSV = MEMBERSHIP_PATH + "membership.csv";
    private static final String CLIENTS_CSV = MEMBERSHIP_PATH + "clients.csv";

    private static final String KEYS_PATH = "src/main/java/pt/tecnico/depchain/keys";
    private static final String KEYS_TRUSTSTORE_PATH = KEYS_PATH + "/truststore.jks";
    private static final String KEYS_CLIENT_TRUSTSTORE_PATH = KEYS_PATH + "/client_truststore.jks";
    private static final String KEY_TRUSTSTORE_PASSWORD = "changeit";
    private static final String THRESHOLD_GROUP_KEY_PATH = KEYS_PATH + "/threshold_group.key";
    private static final String THRESHOLD_SHARE_KEY_PREFIX = KEYS_PATH + "/threshold_share_";

    private static final String CONTRACT_ADDRESS = "0xd8b934580fcE35a11B58C6D73aDeE468a2833fa8";
    private static final Path GENESIS_PATH = Path.of("src/main/resources/evm/genesis.json");
    private static final Path STATE_PATH = Path.of("src/main/resources/evm/state.json");
    private static final Path BLOCKCHAIN_PATH = Path.of("src/main/resources/evm/blockchain");

    private static final Path IST_COIN_ARTIFACT_PATH =
        Path.of("src/main/java/pt/tecnico/depchain/blockchain/build/ISTCoin.json");

    public static String getMembershipPath() { return MEMBERSHIP_PATH; }

    public static String getMembershipCsv() { return MEMBERSHIP_CSV; }

    public static String getClientsCsv() { return CLIENTS_CSV; }

    public static String getKeysPath() { return KEYS_PATH; }

    public static String getKeysTruststorePath() { return KEYS_TRUSTSTORE_PATH; }

    public static String getKeysClientTruststorePath() { return KEYS_CLIENT_TRUSTSTORE_PATH; }

    public static String getThresholdGroupKeyPath() { return THRESHOLD_GROUP_KEY_PATH; }

    public static String getThresholdShareKeyPath(String replicaId) {
        return THRESHOLD_SHARE_KEY_PREFIX + replicaId + ".key";
    }

    public static String getKeyTruststorePassword() { return KEY_TRUSTSTORE_PASSWORD; }

    public static String getContractAddress() { return CONTRACT_ADDRESS; }

    public static Path getGenesisPath() { return GENESIS_PATH; }

    public static Path getStatePath() { return STATE_PATH; }

    public static Path getBlockchainPath() { return BLOCKCHAIN_PATH; }

    public static Path getIstCoinArtifactPath() { return IST_COIN_ARTIFACT_PATH; }
}