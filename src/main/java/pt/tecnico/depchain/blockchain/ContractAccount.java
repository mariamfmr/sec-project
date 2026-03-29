package pt.tecnico.depchain.blockchain;

import java.math.BigInteger;
import java.util.Map;

/**
 * Represents a contract account on the blockchain, including its code and storage.
 */
public class ContractAccount extends Account {

    private final String code; 
    private final Map<String, String> storage;

    public ContractAccount(String address, BigInteger balance, long nonce, String code, Map<String, String> storage) {
        super(address, balance, nonce);
        this.code = code;
        this.storage = storage;
    }

    public String getCode() {
        return this.code;
    }

    public Map<String, String> getStorage() {
        return this.storage;
    }
}