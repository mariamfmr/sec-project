package pt.tecnico.depchain.evm;

public class Block {
    private final long number;
    private final String hash;

    public Block(long number, String hash) {
        this.number = number;
        this.hash = hash;
    }

    public long getNumber() {
        return number;
    }

    public String getHash() {
        return hash;
    }
}