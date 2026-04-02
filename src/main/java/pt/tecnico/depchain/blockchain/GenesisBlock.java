package pt.tecnico.depchain.blockchain;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Represents the genesis block of the blockchain, which initializes the blockchain's state and accounts.
 */
public class GenesisBlock extends Block {
    private final Map<String, Account> state;

    public GenesisBlock(long number, String hash, String previousHash, List<Transaction> transactions,
                        Map<String, Account> state) {
        super(number, hash, previousHash, transactions == null ? Collections.emptyList() : transactions, "");
        this.state = state == null ? Collections.emptyMap() : Collections.unmodifiableMap(state);
    }

    public Map<String, Account> getState() { return this.state; }

    // Loads a GenesisBlock from a JSON file.
    public static GenesisBlock loadFromJson(Path filePath) throws IOException {
        String content = Files.readString(filePath);
        Gson gson = new Gson();

        JsonObject root = gson.fromJson(content, JsonObject.class);
        if (root == null) {
            throw new IOException("Invalid genesis file: empty or malformed JSON");
        }

        String hash = root.has("block_hash") ? root.get("block_hash").getAsString() : "0xgenesis";
        String previousHash = root.has("previous_block_hash") && !root.get("previous_block_hash").isJsonNull()
                                  ? root.get("previous_block_hash").getAsString()
                                  : "0";

        Map<String, Account> state = new HashMap<>();
        JsonObject stateJson =
            root.has("state") && root.get("state").isJsonObject() ? root.getAsJsonObject("state") : new JsonObject();
        for (Map.Entry<String, JsonElement> entry : stateJson.entrySet()) {
            String address = entry.getKey();
            JsonObject accountJson = entry.getValue().getAsJsonObject();
            BigInteger balance = new BigInteger(accountJson.get("balance").getAsString());
            long nonce = accountJson.has("nonce") ? accountJson.get("nonce").getAsLong() : 0L;

            // Preserve contract accounts so callers can attach runtime bytecode and storage.
            if (accountJson.has("storage") && accountJson.get("storage").isJsonObject()) {
                Map<String, String> storage = new HashMap<>();
                JsonObject storageJson = accountJson.getAsJsonObject("storage");
                for (Map.Entry<String, JsonElement> storageEntry : storageJson.entrySet()) {
                    storage.put(storageEntry.getKey(), storageEntry.getValue().getAsString());
                }
                String code = accountJson.has("code") && !accountJson.get("code").isJsonNull()
                                  ? accountJson.get("code").getAsString()
                                  : null;
                state.put(address, new ContractAccount(address, balance, nonce, code, storage));
            } else {
                state.put(address, new Account(address, balance, nonce));
            }
        }

        List<Transaction> transactions = new ArrayList<>();
        JsonArray txsJson = root.has("transactions") && root.get("transactions").isJsonArray()
                                ? root.getAsJsonArray("transactions")
                                : new JsonArray();

        for (JsonElement txElement : txsJson) {
            JsonObject tx = txElement.getAsJsonObject();
            String from = tx.has("from") && !tx.get("from").isJsonNull() ? tx.get("from").getAsString() : null;
            String to = tx.has("to") && !tx.get("to").isJsonNull() ? tx.get("to").getAsString() : null;
            long value = tx.has("value") ? tx.get("value").getAsLong() : 0L;
            long gasLimit = tx.has("gas_limit") ? tx.get("gas_limit").getAsLong() : 21_000L;
            long gasPrice = tx.has("gas_price") ? tx.get("gas_price").getAsLong() : 1L;
            long nonce = tx.has("nonce") ? tx.get("nonce").getAsLong() : 0L;
            String input = tx.has("input") && !tx.get("input").isJsonNull() ? tx.get("input").getAsString() : "";

            transactions.add(Transaction.fromGenesis(from, to, value, gasLimit, gasPrice, nonce, input));
            if (input != null && !input.isEmpty()) {
                System.out.println("Loaded contract-style transaction from genesis: " + from + " -> " + to +
                                   " | value: " + value + " | input: " + input);
            } else {
                System.out.println("Loaded transfer-style transaction from genesis: " + from + " -> " + to +
                                   " | value: " + value);
            }
        }

        GenesisBlock block = new GenesisBlock(0L, hash, previousHash, transactions, state);

        return block;
    }

    // Converts the GenesisBlock into a Block object.
    public Block GenesisToBlock() {
        return new Block(getNumber(), getHash(), getPreviousHash(), getTransactions(), "");
    }
}