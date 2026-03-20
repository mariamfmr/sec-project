package pt.tecnico.depchain.evm;

import java.util.List;

public class Block {
    private final long number;
    private final String hash;
    private final String previousHash;
    private final List<Transaction> transactions;

    public Block(long number, String hash, String previousHash, List<Transaction> transactions) {
        this.number = number;
        this.hash = hash;
        this.previousHash = previousHash;
        this.transactions = transactions;
    }

    public long getNumber() {
        return number;
    }

    public String getHash() {
        return hash;
    }

    public String getPreviousHash() {
        return previousHash;
    }

    public List<Transaction> getTransactions() {
        return transactions;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null || obj.getClass() != getClass()) {
            return false;
        }
        Block other = (Block) obj;
        return this.hash.equals(other.hash) && this.previousHash.equals(other.previousHash)
                && this.transactions.equals(other.transactions);
    }


    @Override
    public String toString() {
        return "Block{" +
                "hash='" + hash + '\'' +
                ", previousHash='" + previousHash + '\'' +
                ", transactions=" + transactions +
                '}';
    }
}