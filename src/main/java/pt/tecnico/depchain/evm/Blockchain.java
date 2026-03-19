package pt.tecnico.depchain.evm;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Queue;
import java.util.Timer;
import java.util.TimerTask;
import java.math.BigInteger;

public class Blockchain {
    private final List<Block> chain = new ArrayList<>();
    private final Queue<Transaction> transactionPool = new LinkedList<>();
    private String previousHash = "0"; // Genesis block's previous hash is 0
    private long blockNumber = 0;
    private final int MAX_TRANSACTIONS_PER_BLOCK = 5;
    private final long BLOCK_CREATION_INTERVAL_MS = 10000; // Create a block every 5 seconds
    private final Map<String, BigInteger> depCoinBalances = new HashMap<>();

    public List<Block> getChain() {
        return chain;
    }

    private BigInteger getDepCoinBalance(String address) {
        BigInteger balance = depCoinBalances.get(address);
        if (balance == null) {
            throw new IllegalArgumentException("Account not found: " + address);
        }
        return balance;
    }

    public void setDepCoinBalance(String address, BigInteger initialBalance) {
        depCoinBalances.put(address, initialBalance);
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
        Transaction tx = new Transaction(from, to, value, gasLimit, gasPrice, ""); // No input data for simple transfers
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
        } // TODO should we prioritize transactions based on gas price?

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

    // Execute smart contract functions.
    // It uses the EVM to execute the contract bytecode with the provided input data
    private void executeTransaction(Transaction tx) {
        try {
            // Validate transaction
            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            BigInteger recipientBalance = getDepCoinBalance(tx.getTo());
            long gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            long gasFee = tx.calculateTransactionFee(gasUsed);

            if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + gasFee)) < 0) {
                throw new IllegalArgumentException("Insufficient balance");
            }

            // Execute transaction
            if (tx.getInput() == null || tx.getInput().isEmpty()) {
                // Native cryptocurrency transfer
                depCoinBalances.put(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(tx.getValue() + gasFee)));
                depCoinBalances.put(tx.getTo(), recipientBalance.add(BigInteger.valueOf(tx.getValue())));
            } else {
                // Smart contract execution
                executeSmartContract(tx.getInput(), tx.getFrom());
            }

            System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
        } catch (Exception e) {
            System.err.println("Transaction failed: " + e.getMessage());
        }
    }

    private void executeSmartContract(String input, String senderAddress) {
        // Use the EVM to execute the smart contract function
        System.out.println("Executing smart contract with input: " + input + " from sender=" + senderAddress);
        // Implementation depends on the EVM setup
    }
}