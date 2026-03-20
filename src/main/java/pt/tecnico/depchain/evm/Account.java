package pt.tecnico.depchain.evm;

import java.math.BigInteger;

public  class Account {

    private BigInteger balance;
    private long nonce;

    public Account(BigInteger balance, long nonce) {
        this.balance = balance;
        this.nonce = nonce;
    }

    public BigInteger getBalance() {
        return this.balance;
    }

    public long getNonce() {
        return this.nonce;
    }

    public void incrementNonce() {
        this.nonce++;
    }

}
