package pt.tecnico.depchain.evm;

import java.math.BigInteger;
import java.security.KeyPair;

public class ExternalTransaction extends Transaction {
    private final BigInteger amount;

    private ExternalTransaction(String from, String to, long value, long gasLimit, long gasPrice, long nonce, BigInteger amount) {
        super(from, to, value, gasLimit, gasPrice, nonce);
        this.amount = amount;
    }

    public static ExternalTransaction create(String from, String to, long value, long gasLimit, long gasPrice, BigInteger amount, long nonce, KeyPair keyPair) throws Exception {
        ExternalTransaction transaction = new ExternalTransaction(from, to, value, gasLimit, gasPrice, nonce, amount);
        transaction.sign(keyPair.getPrivate());
        return transaction;
    }

    public static ExternalTransaction fromGenesis(String from,
                                                  String to,
                                                  long value,
                                                  long gasLimit,
                                                  long gasPrice,
                                                  BigInteger amount,
                                                  long nonce) {
        return new ExternalTransaction(from, to, value, gasLimit, gasPrice, nonce, amount);
    }

    @Override
    public String getInput() {
        return ""; // External transactions do not have input data
    }

    public BigInteger getAmount() {
        return amount;
    }
}