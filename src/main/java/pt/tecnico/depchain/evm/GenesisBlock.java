package pt.tecnico.depchain.evm;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class GenesisBlock extends Block {
    private final Map<String, Account> state;

    public GenesisBlock(long number, String hash, String previousHash, List<Transaction> transactions, Map<String, Account> state) {
        super(number, hash, previousHash, transactions == null ? Collections.emptyList() : transactions);
        this.state = state == null ? Collections.emptyMap() : Collections.unmodifiableMap(state);
    }

    public Map<String, Account> getState() {
        return this.state;
    }

    public static GenesisBlock loadFromJson(Path filePath) throws IOException {
        String content = Files.readString(filePath);
        Gson gson = new Gson();

        // Deserialize directly into GenesisBlock
        GenesisBlock block = gson.fromJson(content, GenesisBlock.class);

        if (block == null) {
            throw new IOException("Invalid genesis file: empty or malformed JSON");
        }

        return block;
    }

    public Block GenesisToBlock() {
        return new Block(getNumber(), getHash(), getPreviousHash(), getTransactions());
    }
}