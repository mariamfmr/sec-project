package pt.tecnico.depchain.evm;

import com.google.gson.Gson;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class GenesisBlock extends Block {
    private final Map<String, BigInteger> initialBalances;
    private final Map<String, Long> initialNonces;

    public GenesisBlock(String hash, String previousHash, List<Transaction> transactions,
            Map<String, BigInteger> initialBalances, Map<String, Long> initialNonces) {
        super(0L, hash, previousHash, transactions == null ? Collections.emptyList() : transactions);
        this.initialBalances = initialBalances == null ? Collections.emptyMap() : Collections.unmodifiableMap(initialBalances);
        this.initialNonces = initialNonces == null ? Collections.emptyMap() : Collections.unmodifiableMap(initialNonces);
    }

    public Map<String, BigInteger> getInitialBalances() {
        return initialBalances;
    }

    public Map<String, Long> getInitialNonces() {
        return initialNonces;
    }

    public static GenesisBlock loadFromJson(Path filePath) throws IOException {
        String content = Files.readString(filePath);
        Gson gson = new Gson();
        GenesisDocument doc = gson.fromJson(content, GenesisDocument.class);

        if (doc == null) {
            throw new IOException("Invalid genesis file: empty or malformed JSON");
        }

        Map<String, BigInteger> balances = new HashMap<>();
        Map<String, Long> nonces = new HashMap<>();

        if (doc.state != null) {
            for (Map.Entry<String, AccountState> entry : doc.state.entrySet()) {
                String address = entry.getKey();
                AccountState state = entry.getValue();

                BigInteger balance = state != null && state.balance != null
                        ? new BigInteger(state.balance)
                        : BigInteger.ZERO;
                long nonce = state != null ? state.nonce : 0L;

                balances.put(address, balance);
                nonces.put(address, nonce);
            }
        }

        List<Transaction> txs = new ArrayList<>();
        if (doc.transactions != null) {
            for (GenesisTransaction tx : doc.transactions) {
                txs.add(new Transaction(
                        tx.from,
                        tx.to,
                        tx.value,
                        tx.gas_limit,
                        tx.gas_price,
                        tx.input));
            }
        }

        String hash = doc.block_hash != null ? doc.block_hash : generateGenesisHash(doc);
        return new GenesisBlock(hash, doc.previous_block_hash, txs, balances, nonces);
    }

    private static String generateGenesisHash(GenesisDocument doc) {
        return "0x" + Integer.toHexString(Objects.hash(doc.previous_block_hash, doc.transactions, doc.state));
    }

    private static class GenesisDocument {
        String block_hash;
        String previous_block_hash;
        List<GenesisTransaction> transactions;
        Map<String, AccountState> state;
    }

    private static class GenesisTransaction {
        String from;
        String to;
        long value;
        long gas_limit;
        long gas_price;
        String input;
    }

    private static class AccountState {
        String balance;
        long nonce;
    }
}