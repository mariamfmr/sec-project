package pt.tecnico.depchain.evm;

import java.math.BigInteger;
import java.security.KeyPair;

public class ExternalTransaction extends Transaction {

    private ExternalTransaction(String from, String to, long value, long gasLimit, long gasPrice, long nonce) {
        super(from, to, value, gasLimit, gasPrice, nonce);
    }

    public static ExternalTransaction create(String from, String to, long value, long gasLimit, long gasPrice, long nonce, KeyPair keyPair) throws Exception {
        ExternalTransaction transaction = new ExternalTransaction(from, to, value, gasLimit, gasPrice, nonce);
        transaction.sign(keyPair.getPrivate());
        return transaction;
    }

    public static ExternalTransaction fromGenesis(String from,
                                                  String to,
                                                  long value,
                                                  long gasLimit,
                                                  long gasPrice,
                                                  long nonce) {
        return new ExternalTransaction(from, to, value, gasLimit, gasPrice, nonce);
    }

    @Override
    public String getInput() {
        return ""; // External transactions do not have input data
    }
}