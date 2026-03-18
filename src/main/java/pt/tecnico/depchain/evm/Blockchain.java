package pt.tecnico.depchain.evm;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.Timer;
import java.util.TimerTask;

public class Blockchain {
    private final List<Block> chain = new ArrayList<>();
    private final Queue<Transaction> transactionPool = new LinkedList<>();
    private String previousHash = "0"; // Genesis block's previous hash is 0
    private long blockNumber = 0;
    private final int MAX_TRANSACTIONS_PER_BLOCK = 5;
    private final long BLOCK_CREATION_INTERVAL_MS = 10000; // Create a block every 5 seconds

    public List<Block> getChain() {
        return chain;
    }

    public Blockchain() {
        // Start the timer to create blocks periodically
        Timer timer = new Timer();
        timer.schedule(new TimerTask() {
            @Override
            public void run() {
                createBlock();
            }
        }, 0, BLOCK_CREATION_INTERVAL_MS); // Create a block
    }

    // Handle client requests by adding transactions to the pool
    public void handleClientRequest(String from, String to, long value, long gasLimit, long gasPrice) {
        Transaction tx = new Transaction(from, to, value, gasLimit, gasPrice);
        transactionPool.add(tx);
        System.out.println("Transaction added: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
    }

    // Create a block from the transaction pool
    private void createBlock() {
        if (transactionPool.isEmpty()) {
            System.out.println("No transactions to create a block.");
            return;
        }

        List<Transaction> transactions = new ArrayList<>();
        while (!transactionPool.isEmpty() && transactions.size() < MAX_TRANSACTIONS_PER_BLOCK) {
            transactions.add(transactionPool.poll());
        }

        String blockHash = generateBlockHash(blockNumber, previousHash, transactions);
        Block block = new Block(blockNumber, blockHash, previousHash, transactions);
        chain.add(block);
        previousHash = blockHash;
        blockNumber++;

        System.out.println("Block created: " + block.getNumber() + " with " + transactions.size() + " transactions.");
    }

    // Generate a simple hash for the block
    private String generateBlockHash(long blockNumber, String previousHash, List<Transaction> transactions) {
        return String.valueOf((blockNumber + previousHash + transactions.toString()).hashCode());
    }

    // Print the blockchain
    public void printBlockchain() {
        System.out.println("Blockchain:");
        for (Block block : chain) {
            System.out.println("Block " + block.getNumber() + ": " + block.getTransactions().size() + " transactions, Hash: " + block.getHash());
        }
    }
}