package pt.tecnico.depchain.evm;

import java.security.KeyPair;

public class ExternalTransaction extends Transaction {

    private ExternalTransaction(String from, String to, long value, long gasLimit, long gasPrice, long nonce, boolean genesisTransaction) {
        super(from, to, value, gasLimit, gasPrice, nonce, genesisTransaction);
    }

    public static ExternalTransaction create(String from, String to, long value, long gasLimit, long gasPrice, long nonce, KeyPair keyPair) throws Exception {
        ExternalTransaction transaction = new ExternalTransaction(from, to, value, gasLimit, gasPrice, nonce, false);
        transaction.sign(keyPair.getPrivate());
        return transaction;
    }

    public static ExternalTransaction fromGenesis(String from,
                                                  String to,
                                                  long value,
                                                  long gasLimit,
                                                  long gasPrice,
                                                  long nonce) {
        return new ExternalTransaction(from, to, value, gasLimit, gasPrice, nonce, true);
    }

    @Override
    public String getInput() {
        return ""; // External transactions do not have input data
    }
}