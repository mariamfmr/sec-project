package pt.tecnico.depchain.evm;

import java.util.ArrayList;
import java.util.List;

public class Blockchain {
    private final List<Block> chain = new ArrayList<>();
    private String previousHash = "0"; // Genesis block's previous hash is 0
    private long blockNumber = 0;

    public void addBlock(List<Transaction> transactions) {
        String blockHash = generateBlockHash(blockNumber, previousHash, transactions);
        Block block = new Block(blockNumber, blockHash, previousHash, transactions);
        chain.add(block);
        previousHash = blockHash;
        blockNumber++;
        System.out.println("Block added: " + block.getNumber() + " with hash: " + block.getHash());
    }

    private String generateBlockHash(long blockNumber, String previousHash, List<Transaction> transactions) {
        return String.valueOf((blockNumber + previousHash + transactions.toString()).hashCode());
    }

    public List<Block> getChain() {
        return chain;
    }
}