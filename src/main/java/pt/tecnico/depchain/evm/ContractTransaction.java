package pt.tecnico.depchain.evm;

import java.security.KeyPair;

public class ContractTransaction extends Transaction {
    private final String callData;

    private ContractTransaction(String from, String to, long value, long gasLimit, long gasPrice, String callData, long nonce) {
        super(from, to, value, gasLimit, gasPrice, nonce);
        this.callData = callData;
    }

    public static ContractTransaction create(String from, String to, long value, long gasLimit, long gasPrice, String callData, long nonce, KeyPair keyPair) throws Exception {
        ContractTransaction transaction = new ContractTransaction(from, to, value, gasLimit, gasPrice, callData, nonce);
        transaction.sign(keyPair.getPrivate());
        return transaction;
    }

    public static ContractTransaction fromGenesis(String from,
                                                  String to,
                                                  long value,
                                                  long gasLimit,
                                                  long gasPrice,
                                                  String callData,
                                                  long nonce) {
        return new ContractTransaction(from, to, value, gasLimit, gasPrice, callData, nonce);
    }

    public String getCallData() {
        return callData;
    }

    @Override
    public String getInput() {
        return callData; // Contract transactions use callData as input
    }
}