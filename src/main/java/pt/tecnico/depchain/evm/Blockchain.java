package pt.tecnico.depchain.evm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

import org.hyperledger.besu.evm.EvmSpecVersion;
import org.hyperledger.besu.evm.fluent.EVMExecutor;
import org.hyperledger.besu.datatypes.Address;
import org.hyperledger.besu.evm.fluent.SimpleWorld;
import org.apache.tuweni.bytes.Bytes;

public class Blockchain {

    // In-memory blockchain representation
    private final List<Block> chain = new ArrayList<>();

    // Track balances for native cryptocurrency 
    private final Map<String, Account> accounts = new HashMap<>();

    // Track blockchain state for validation
    private String previousHash = "0";
    private long blockNumber = 0;

    private static final Path GENESIS_PATH = Path.of("src/main/resources/evm/genesis.json");
    private static final Path BLOCK_PERSISTENCE_DIR = Path.of("target/depchain-blocks");
    private static final Path IST_COIN_BYTECODE_PATH = Path.of("src/main/java/pt/tecnico/depchain/evm/build/ISTCoin.bin");
    
    // Gson instance for JSON serialization/deserialization
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    // Get the current nonce for an account
    public synchronized long getAccountNonce(String address) {
        Account account = accounts.get(address);
        return account != null ? account.getNonce() : 0L;
    }

    // Get the current blockchain chain
    public List<Block> getChain() {
        return chain;
    }

    // Get the current transaction pool
    private BigInteger getDepCoinBalance(String address) {
        Account account = accounts.get(address);
        BigInteger balance = account != null ? account.getBalance() : null;
        if (balance == null) {
            throw new IllegalArgumentException("Account not found: " + address);
        }
        return balance;
    }

    private String loadISTCoinBytecode() throws IOException {
        return Files.readString(IST_COIN_BYTECODE_PATH).trim();
    }

    // Set initial balance for an account 
    public void setDepCoinBalance(String address, BigInteger initialBalance) {
        accounts.put(address, new Account(address, initialBalance, 0L));
    }

    // Initialize the blockchain with a genesis block that sets up initial account balances and nonces.
    public Blockchain() {
        initializeGenesisBlock();
    }

    // Called after consensus decide. All replicas apply the block by validating and executing transactions.
    // Validation is state-based (nonce, balance, gas). All replicas must reach consensus: either ALL accept or ALL reject.
    public synchronized void applyCommittedBlock(Block committedBlock) {
        if (committedBlock == null) {
            throw new IllegalStateException("Committed block cannot be null");
        }

        // Validate block chain integrity
        if (!committedBlock.getPreviousHash().equals(previousHash)) {
            throw new IllegalStateException("Block chain broken: previousHash mismatch. Expected: " + previousHash +
                    ", got: " + committedBlock.getPreviousHash());
        }

        if (committedBlock.getNumber() != blockNumber) {
            throw new IllegalStateException("Block number mismatch. Expected: " + blockNumber +
                    ", got: " + committedBlock.getNumber());
        }

        // Validate all transactions before executing any
        // This ensures all replicas either accept or reject the block together
        for (Transaction tx : committedBlock.getTransactions()) {
            if (!isTransactionValidByState(tx)) {
                throw new IllegalStateException("Invalid transaction in block: " + tx.getFrom() + " -> " +
                        tx.getTo() + " : " + tx.getValue());
            }
        }

        // Execute all transactions (now guaranteed to be valid)
        for (Transaction tx : committedBlock.getTransactions()) {
            if (!executeTransaction(tx)) {
                throw new IllegalStateException("Failed to execute transaction in committed block: " + tx);
            }
        }

        chain.add(committedBlock);
        previousHash = committedBlock.getHash();
        blockNumber = committedBlock.getNumber() + 1;
        persistBlock(committedBlock);

        System.out.println("Committed block applied: " + committedBlock.getNumber() +
                " with " + committedBlock.getTransactions().size() + " transactions.");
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
            if (tx.getInput() == "") {
                // Native cryptocurrency transfer
                if (tx.getTo() == null || tx.getTo().isEmpty()) {
                    throw new IllegalArgumentException("Recipient address is required for external transfer");
                }
                BigInteger recipientBalance = getDepCoinBalance(tx.getTo());
                accounts.put(tx.getFrom(), new Account(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(tx.getValue() + gasFee)),
                        getAccountNonce(tx.getFrom())));
                accounts.put(tx.getTo(), new Account(tx.getTo(), recipientBalance.add(BigInteger.valueOf(tx.getValue())),
                        getAccountNonce(tx.getTo())));
            } else {
                // Smart contract execution
                executeSmartContract(tx.getInput(), tx.getFrom());
                accounts.put(tx.getFrom(), new Account(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(gasFee)),
                        getAccountNonce(tx.getFrom())));
            }

            if (accounts.containsKey(tx.getFrom())) {
                accounts.get(tx.getFrom()).incrementNonce(); // Increment nonce after successful execution
            } else {
                throw new IllegalStateException("Account not found: " + tx.getFrom());
            }

            System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
            return true;
        } catch (Exception e) {
            System.err.println("Transaction failed: " + e.getMessage());
            return false;
        }
    }

    // Validate transaction by state rules: nonce, balance, gas
    public boolean isTransactionValidByState(Transaction tx) {
        try {
            // Validate nonce to prevent replay attacks
            long expectedNonce = accounts.containsKey(tx.getFrom()) ? accounts.get(tx.getFrom()).getNonce() : 0L;
            if (tx.getNonce() != expectedNonce) {
                System.err.println("Nonce mismatch for " + tx.getFrom() + ": expected " + expectedNonce +
                        ", got " + tx.getNonce());
                return false;
            }

            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            long gasFee = tx.calculateTransactionFee(gasUsed);

            if (tx.getGasLimit() <= 0 || tx.getGasPrice() <= 0) {
                return false;
            }

            if (tx.getValue() < 0) {
                return false;
            }

            if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + gasFee)) < 0) {
                System.err.println("Insufficient balance for " + tx.getFrom() + ": have " + senderBalance +
                        ", need " + (tx.getValue() + gasFee));
                return false;
            }

            if ((tx.getInput() == null || tx.getInput().isEmpty()) && tx.getTo() == null) {
                System.err.println("Invalid tx: no recipient and no smart contract input");
                return false;
            }

            if ((tx.getInput() == null || tx.getInput().isEmpty()) && !accounts.containsKey(tx.getTo())) {
                System.err.println("Recipient account not found: " + tx.getTo());
                return false;
            }

            return true;
        } catch (Exception e) {
            System.err.println("Validation error: " + e.getMessage());
            return false;
        }
    }

    private void executeSmartContract(String input, String senderAddress) {
        try {
            System.out.println("Executing smart contract with input: " + input + " from sender=" + senderAddress);

            // Create an EVM executor
            var executor = EVMExecutor.evm(EvmSpecVersion.CANCUN);

            // Set up the sender, receiver, and world state
            Address sender = Address.fromHexString(senderAddress);
            Address contractAddress = Address.contractAddress(sender, getAccountNonce(senderAddress));
            SimpleWorld world = new SimpleWorld(); // Local variable for world state

            executor.code(Bytes.fromHexString(input)); // Set the contract bytecode
            executor.sender(sender);
            executor.receiver(contractAddress);
            executor.worldUpdater(world.updater());
            executor.commitWorldState();

            // Execute the contract
            executor.execute();

            System.out.println("[EVMExecutor] Smart contract executed successfully.");
        } catch (Exception e) {
            System.err.println("[EVMExecutor] Error during smart contract execution: " + e.getMessage());
        }
    }

    private void initializeGenesisBlock() {
        try {
            if (!Files.exists(GENESIS_PATH)) {
                System.err.println("Genesis file not found at " + GENESIS_PATH.toAbsolutePath());
                return;
            }

            GenesisBlock genesis = GenesisBlock.loadFromJson(GENESIS_PATH);
            String istCoinBytecode = loadISTCoinBytecode();

            accounts.putAll(genesis.getState());

            // Deploy those accounts as EOA's on the blockchain

            // Materialize the initial world-state by executing genesis transactions.
            for (Transaction tx : genesis.getTransactions()) {
                if (!isTransactionValidByState(tx)) {
                    throw new IllegalStateException("Invalid transaction in genesis: " + tx);
                }
                if (!executeTransaction(tx)) {
                    throw new IllegalStateException("Failed executing genesis transaction: " + tx);
                }
            }

            chain.add(genesis);
            previousHash = genesis.getHash();
            blockNumber = 1;

            persistBlock(genesis);
            System.out.println("Genesis block loaded with " + genesis.getState().size() + " accounts.");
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

            for (Map.Entry<String, Account> entry : accounts.entrySet()) {
                String address = entry.getKey();
                PersistedAccountState accountState = new PersistedAccountState();
                accountState.balance = entry.getValue().getBalance().toString();
                accountState.nonce = entry.getValue().getNonce();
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
        long nonce;
        String input;

        static PersistedTransaction from(Transaction tx) {
            PersistedTransaction persisted = new PersistedTransaction();
            persisted.from = tx.getFrom();
            persisted.to = tx.getTo();
            persisted.value = tx.getValue();
            persisted.gas_limit = tx.getGasLimit();
            persisted.gas_price = tx.getGasPrice();
            persisted.nonce = tx.getNonce();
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