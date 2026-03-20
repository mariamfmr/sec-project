package pt.tecnico.depchain.evm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Queue;
import java.util.Timer;
import java.util.TimerTask;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

public class Blockchain {
    private final List<Block> chain = new ArrayList<>();
    private final Queue<Transaction> transactionPool = new LinkedList<>();
    private String previousHash = "0"; // Genesis block's previous hash is 0
    private long blockNumber = 0;
    private final int MAX_TRANSACTIONS_PER_BLOCK = 5;
    private final long BLOCK_CREATION_INTERVAL_MS = 10000; // Create a block every 5 seconds
    private final Map<String, BigInteger> depCoinBalances = new HashMap<>();
    private final Map<String, Long> depCoinNonces = new HashMap<>();
    private static final Path GENESIS_PATH = Path.of("src/main/resources/evm/genesis.json");
    private static final Path BLOCK_PERSISTENCE_DIR = Path.of("target/depchain-blocks");
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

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
        depCoinNonces.putIfAbsent(address, 0L);
    }

    public Blockchain() {
        initializeGenesisBlock();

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

        List<Transaction> candidates = new ArrayList<>();
        while (!transactionPool.isEmpty() && candidates.size() < MAX_TRANSACTIONS_PER_BLOCK) {
            candidates.add(transactionPool.poll());
        }

        candidates.sort(Comparator.comparingLong((Transaction t) ->
                t.calculateTransactionFee(t.getGasLimit())).reversed());

        List<Transaction> transactions = new ArrayList<>();
        for (Transaction tx : candidates) {
            if (executeTransaction(tx)) {
                transactions.add(tx);
            }
        }

        if (transactions.isEmpty()) {
            System.out.println("No valid transactions to include in block.");
            return;
        }

        String blockHash = generateBlockHash(blockNumber, previousHash, transactions);
        Block block = new Block(blockNumber, blockHash, previousHash, transactions);
        chain.add(block);
        previousHash = blockHash;
        blockNumber++;
        persistBlock(block);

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
    private boolean executeTransaction(Transaction tx) {
        try {
            // Validate transaction
            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            long gasFee = tx.calculateTransactionFee(gasUsed);

            if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + gasFee)) < 0) {
                throw new IllegalArgumentException("Insufficient balance");
            }

            // Execute transaction
            if (tx.getInput() == null || tx.getInput().isEmpty()) {
                // Native cryptocurrency transfer
                BigInteger recipientBalance = getDepCoinBalance(tx.getTo());
                depCoinBalances.put(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(tx.getValue() + gasFee)));
                depCoinBalances.put(tx.getTo(), recipientBalance.add(BigInteger.valueOf(tx.getValue())));
            } else {
                // Smart contract execution
                executeSmartContract(tx.getInput(), tx.getFrom());
                depCoinBalances.put(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(gasFee)));
            }

            depCoinNonces.put(tx.getFrom(), depCoinNonces.getOrDefault(tx.getFrom(), 0L) + 1L);

            System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
            return true;
        } catch (Exception e) {
            System.err.println("Transaction failed: " + e.getMessage());
            return false;
        }
    }

    private void executeSmartContract(String input, String senderAddress) {
        // Use the EVM to execute the smart contract function
        System.out.println("Executing smart contract with input: " + input + " from sender=" + senderAddress);
        // Implementation depends on the EVM setup
    }

    private void initializeGenesisBlock() {
        try {
            if (!Files.exists(GENESIS_PATH)) {
                System.err.println("Genesis file not found at " + GENESIS_PATH.toAbsolutePath());
                return;
            }

            GenesisBlock genesis = GenesisBlock.loadFromJson(GENESIS_PATH);
            depCoinBalances.putAll(genesis.getInitialBalances());
            depCoinNonces.putAll(genesis.getInitialNonces());

            chain.add(genesis);
            previousHash = genesis.getHash();
            blockNumber = 1;

            persistBlock(genesis);
            System.out.println("Genesis block loaded with " + genesis.getInitialBalances().size() + " accounts.");
        } catch (Exception e) {
            System.err.println("Failed to initialize genesis block: " + e.getMessage());
        }
    }

    private void persistBlock(Block block) {
        try {
            Files.createDirectories(BLOCK_PERSISTENCE_DIR);

            PersistedBlock persisted = new PersistedBlock();
            persisted.block_hash = block.getHash();
            persisted.previous_block_hash = block.getPreviousHash();
            persisted.transactions = block.getTransactions().stream().map(PersistedTransaction::from).collect(Collectors.toList());
            persisted.state = new HashMap<>();

            for (Map.Entry<String, BigInteger> entry : depCoinBalances.entrySet()) {
                String address = entry.getKey();
                PersistedAccountState accountState = new PersistedAccountState();
                accountState.balance = entry.getValue().toString();
                accountState.nonce = depCoinNonces.getOrDefault(address, 0L);
                persisted.state.put(address, accountState);
            }

            Path filePath = BLOCK_PERSISTENCE_DIR.resolve("block-" + block.getNumber() + ".json");
            Files.writeString(filePath, gson.toJson(persisted));
        } catch (IOException e) {
            System.err.println("Failed to persist block " + block.getNumber() + ": " + e.getMessage());
        }
    }

    @SuppressWarnings("unused")
    private static class PersistedBlock {
        String block_hash;
        String previous_block_hash;
        List<PersistedTransaction> transactions;
        Map<String, PersistedAccountState> state;
    }

    @SuppressWarnings("unused")
    private static class PersistedTransaction {
        String from;
        String to;
        long value;
        long gas_limit;
        long gas_price;
        String input;

        static PersistedTransaction from(Transaction tx) {
            PersistedTransaction persisted = new PersistedTransaction();
            persisted.from = tx.getFrom();
            persisted.to = tx.getTo();
            persisted.value = tx.getValue();
            persisted.gas_limit = tx.getGasLimit();
            persisted.gas_price = tx.getGasPrice();
            persisted.input = tx.getInput();
            return persisted;
        }
    }

    @SuppressWarnings("unused")
    private static class PersistedAccountState {
        String balance;
        long nonce;
    }
}