package pt.tecnico.depchain.blockchain;

import java.math.BigInteger;

/**
 * Represents a blockchain account.
 */
public class Account {

    private String address;
    private BigInteger balance;
    private long nonce;

    public Account(String address, BigInteger balance, long nonce) {
        this.address = address;
        this.balance = balance;
        this.nonce = nonce;
    }

    public String getAddress() {
        return this.address;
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
