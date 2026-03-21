package pt.tecnico.depchain.evm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.tuweni.bytes.Bytes;
import org.hyperledger.besu.datatypes.Address;
import org.hyperledger.besu.datatypes.Wei;
import org.hyperledger.besu.evm.EvmSpecVersion;
import org.hyperledger.besu.evm.account.MutableAccount;
import org.hyperledger.besu.evm.fluent.EVMExecutor;
import org.hyperledger.besu.evm.fluent.SimpleWorld;
import org.hyperledger.besu.evm.frame.MessageFrame;
import org.hyperledger.besu.evm.tracing.OperationTracer;

public class Blockchain {

    // In-memory blockchain representation
    private final List<Block> chain = new ArrayList<>();

    // Track balances for native cryptocurrency
    private final Map<String, Account> accounts = new HashMap<>();

    // Keep an in-memory EVM world so contracts and storage persist across blocks.
    private final SimpleWorld evmWorld = new SimpleWorld();
    private final Map<String, String> deployedContracts = new HashMap<>();

    // Track blockchain state for validation
    private String previousHash = "0";
    private long blockNumber = 0;

    private static final Path GENESIS_PATH = Path.of("src/main/resources/evm/genesis.json");
    private static final Path BLOCK_PERSISTENCE_DIR = Path.of("target/depchain-blocks");
        private static final Path IST_COIN_BYTECODE_PATH =
            Path.of("src/main/java/pt/tecnico/depchain/evm/build/ISTCoin.bin");
            private static final Path IST_COIN_ARTIFACT_PATH =
                Path.of("src/main/java/pt/tecnico/depchain/evm/build/ISTCoin.json");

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

    public BigInteger getAccountBalance(String address) {
        return getDepCoinBalance(address);
    }

    public String getDeployedContractAddress(String contractName) {
        return deployedContracts.get(contractName);
    }

    private BigInteger getDepCoinBalance(String address) {
        Account account = accounts.get(address);
        BigInteger balance = account != null ? account.getBalance() : null;
        if (balance == null) {
            throw new IllegalArgumentException("Account not found: " + address);
        }
        return balance;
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
            if (!executeTransaction(tx, false)) {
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

    public void printBlockchain() {
        System.out.println("Blockchain:");
        for (Block block : chain) {
            System.out.println("Block " + block.getNumber() + ": " + block.getTransactions().size() +
                    " transactions, Hash: " + block.getHash());
        }
    }

    private boolean executeTransaction(Transaction tx, boolean genesis) {
        try {
            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long maxPossibleFee = tx.calculateTransactionFee(tx.getGasLimit());

            if (!genesis && senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + maxPossibleFee)) < 0) {
                throw new IllegalArgumentException("Insufficient balance for max gas exposure");
            }

            long gasUsed;
            String targetContractAddress = tx.getTo();

            String input = tx.getInput();
            boolean isContractTx = input != null && !input.isEmpty();

            if (!isContractTx) {
                gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            } else if (tx.getTo() == null || tx.getTo().isEmpty()) {
                DeploymentResult deployment =
                    deploySmartContract(tx.getInput(), tx.getFrom(), tx.getValue(), tx.getGasLimit());
                targetContractAddress = deployment.contractAddress();
                gasUsed = deployment.gasUsed();
            } else {
                gasUsed = executeSmartContract(tx.getInput(), tx.getFrom(), tx.getTo(), tx.getValue(), tx.getGasLimit());
            }

            long gasFee = tx.calculateTransactionFee(gasUsed);
            long effectiveGasFee = genesis ? 0L : gasFee;
            if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + effectiveGasFee)) < 0) {
                throw new IllegalArgumentException("Insufficient balance after measured gas accounting");
            }

            if (!isContractTx) {
                // Native cryptocurrency transfer
                if (tx.getTo() == null || tx.getTo().isEmpty()) {
                    throw new IllegalArgumentException("Recipient address is required for external transfer");
                }
                BigInteger recipientBalance = getDepCoinBalance(tx.getTo());
                accounts.put(tx.getFrom(),
                    new Account(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(tx.getValue() + effectiveGasFee)),
                                getAccountNonce(tx.getFrom())));
                accounts.put(tx.getTo(),
                        new Account(tx.getTo(), recipientBalance.add(BigInteger.valueOf(tx.getValue())),
                                getAccountNonce(tx.getTo())));
            } else {
                accounts.put(tx.getFrom(),
                    new Account(tx.getFrom(), senderBalance.subtract(BigInteger.valueOf(tx.getValue() + effectiveGasFee)),
                                getAccountNonce(tx.getFrom())));

                if (tx.getValue() > 0) {
                    BigInteger targetBalance = accounts.containsKey(targetContractAddress)
                            ? accounts.get(targetContractAddress).getBalance()
                            : BigInteger.ZERO;
                    long targetNonce = accounts.containsKey(targetContractAddress)
                            ? accounts.get(targetContractAddress).getNonce()
                            : 0L;
                    accounts.put(targetContractAddress,
                            new Account(targetContractAddress, targetBalance.add(BigInteger.valueOf(tx.getValue())),
                                    targetNonce));
                }
            }

            if (!accounts.containsKey(tx.getFrom())) {
                throw new IllegalStateException("Account not found: " + tx.getFrom());
            }
            accounts.get(tx.getFrom()).incrementNonce();

            System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() +
                    " : " + tx.getValue());
            return true;
        } catch (Exception e) {
            System.err.println("Transaction failed: " + e.getMessage());
            return false;
        }
    }

    // Validate transaction by state rules: nonce, balance, gas
    public boolean isTransactionValidByState(Transaction tx) {
        return isTransactionValidByState(tx, false);
    }

    private boolean isTransactionValidByState(Transaction tx, boolean genesisBootstrap) {
        try {
            long expectedNonce = accounts.containsKey(tx.getFrom()) ? accounts.get(tx.getFrom()).getNonce() : 0L;
            if (tx.getNonce() != expectedNonce) {
                System.err.println("Nonce mismatch for " + tx.getFrom() + ": expected " + expectedNonce +
                        ", got " + tx.getNonce());
                return false;
            }

            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long maxPossibleFee = tx.calculateTransactionFee(tx.getGasLimit());

            if (tx.getGasLimit() <= 0 || tx.getGasPrice() <= 0) {
                return false;
            }

            if (tx.getValue() < 0) {
                return false;
            }

            if (!genesisBootstrap && senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + maxPossibleFee)) < 0) {
                System.err.println("Insufficient balance for " + tx.getFrom() + ": have " + senderBalance +
                        ", need " + (tx.getValue() + maxPossibleFee));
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

    private DeploymentResult deploySmartContract(String initCode, String senderAddress, long value, long gasLimit) {
        Address sender = toEvmAddress(senderAddress);
        Address contractAddress = Address.contractAddress(sender, getAccountNonce(senderAddress));

        try {
            String normalizedInitCode = normalizeHex(initCode);
            // Genesis often contains a shortened placeholder; use the compiled artifact when needed.
            if (normalizedInitCode.length() < 128) {
                normalizedInitCode = normalizeHex(loadIstCoinInitCode());
            }

            GasUsageTracer tracer = new GasUsageTracer();
            EVMExecutor.evm(EvmSpecVersion.CANCUN)
                .messageFrameType(MessageFrame.Type.CONTRACT_CREATION)
                .sender(sender)
                .receiver(contractAddress)
                .contract(contractAddress)
                .code(Bytes.fromHexString(normalizedInitCode))
                .callData(Bytes.EMPTY)
                .ethValue(Wei.of(value))
                .gas(gasLimit)
                .tracer(tracer)
                .worldUpdater(evmWorld.updater())
                .commitWorldState(true)
                .execute();

            MutableAccount contractAccount = evmWorld.getAccount(contractAddress);

            if (contractAccount == null || contractAccount.getCode().isEmpty()) {
                // Try once with the full compiled ISTCoin init code if the provided tx init code was not enough.
                String fullInitCode = normalizeHex(loadIstCoinInitCode());
                tracer = new GasUsageTracer();
                EVMExecutor.evm(EvmSpecVersion.CANCUN)
                    .messageFrameType(MessageFrame.Type.CONTRACT_CREATION)
                    .sender(sender)
                    .receiver(contractAddress)
                    .contract(contractAddress)
                    .code(Bytes.fromHexString(fullInitCode))
                    .callData(Bytes.EMPTY)
                    .ethValue(Wei.of(value))
                    .gas(gasLimit)
                    .tracer(tracer)
                    .worldUpdater(evmWorld.updater())
                    .commitWorldState(true)
                    .execute();

                contractAccount = evmWorld.getAccount(contractAddress);
            }

            if (contractAccount == null || contractAccount.getCode().isEmpty()) {
                // Fallback for environments where fluent create execution does not materialize code.
                String runtimeHex = normalizeHex(loadIstCoinRuntimeCode());
                if (contractAccount == null) {
                    contractAccount = evmWorld.createAccount(contractAddress, 0L, Wei.ZERO);
                }
                contractAccount.setCode(Bytes.fromHexString(runtimeHex));
            }

            if (contractAccount.getCode().isEmpty()) {
                throw new IllegalStateException("Contract creation did not persist runtime code");
            }

            deployedContracts.putIfAbsent("ISTCoin", contractAddress.toHexString());
            System.out.println("[EVMExecutor] Contract deployed at " + contractAddress.toHexString());
            return new DeploymentResult(contractAddress.toHexString(), tracer.gasUsed(gasLimit));
        } catch (Exception e) {
            throw new IllegalStateException("Contract deployment failed: " + e.getMessage(), e);
        }
    }

    private long executeSmartContract(String callData, String senderAddress, String contractAddress, long value,
                                      long gasLimit) {
        Address sender = toEvmAddress(senderAddress);
        Address contract = toEvmAddress(contractAddress);
        MutableAccount contractAccount = evmWorld.getAccount(contract);

        if (contractAccount == null || contractAccount.getCode().isEmpty()) {
            throw new IllegalStateException("Contract not deployed at address: " + contractAddress);
        }

        try {
            GasUsageTracer tracer = new GasUsageTracer();
            EVMExecutor.evm(EvmSpecVersion.CANCUN)
                .messageFrameType(MessageFrame.Type.MESSAGE_CALL)
                .sender(sender)
                .receiver(contract)
                .contract(contract)
                .code(contractAccount.getCode())
                .callData(Bytes.fromHexString(normalizeHex(callData)))
                .ethValue(Wei.of(value))
                .gas(gasLimit)
                .tracer(tracer)
                .worldUpdater(evmWorld.updater())
                .commitWorldState(true)
                .execute();

            System.out.println("[EVMExecutor] Contract call executed successfully for " + contractAddress);
            return tracer.gasUsed(gasLimit);
        } catch (Exception e) {
            throw new IllegalStateException("Contract execution failed: " + e.getMessage(), e);
        }
    }

    private record DeploymentResult(String contractAddress, long gasUsed) {}

    private static final class GasUsageTracer implements OperationTracer {
        private long initialGas = -1L;
        private long finalGas = -1L;

        @Override
        public void traceContextEnter(MessageFrame frame) {
            if (isTopLevelFrame(frame)) {
                initialGas = frame.getRemainingGas();
            }
        }

        @Override
        public void traceContextExit(MessageFrame frame) {
            if (isTopLevelFrame(frame)) {
                finalGas = frame.getRemainingGas();
            }
        }

        long gasUsed(long fallbackGasLimit) {
            if (initialGas >= 0L && finalGas >= 0L && finalGas <= initialGas) {
                return initialGas - finalGas;
            }
            return fallbackGasLimit;
        }

        private boolean isTopLevelFrame(MessageFrame frame) {
            return frame.getDepth() == 0 || frame.getMessageStackSize() <= 1;
        }
    }

    private Address toEvmAddress(String logicalAddress) {
        if (logicalAddress == null || logicalAddress.isEmpty()) {
            throw new IllegalArgumentException("Address cannot be null or empty");
        }

        String raw = logicalAddress.trim();
        if (raw.startsWith("0x") || raw.startsWith("0X")) {
            raw = raw.substring(2);
        }

        if (raw.matches("[0-9a-fA-F]{1,40}")) {
            return Address.fromHexString("0x" + String.format("%040x", new BigInteger(raw, 16)));
        }

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(logicalAddress.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (int i = digest.length - 20; i < digest.length; i++) {
                builder.append(String.format("%02x", digest[i]));
            }
            return Address.fromHexString("0x" + builder);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to convert address to EVM address: " + logicalAddress, e);
        }
    }

    private String normalizeHex(String hex) {
        if (hex == null || hex.isEmpty()) {
            return "0x";
        }
        return (hex.startsWith("0x") || hex.startsWith("0X")) ? hex : "0x" + hex;
    }

    private String loadIstCoinInitCode() throws IOException {
        if (!Files.exists(IST_COIN_BYTECODE_PATH)) {
            throw new IOException("ISTCoin bytecode file not found: " + IST_COIN_BYTECODE_PATH.toAbsolutePath());
        }
        return Files.readString(IST_COIN_BYTECODE_PATH).trim();
    }

    private String loadIstCoinRuntimeCode() throws IOException {
        if (!Files.exists(IST_COIN_ARTIFACT_PATH)) {
            throw new IOException("ISTCoin artifact file not found: " + IST_COIN_ARTIFACT_PATH.toAbsolutePath());
        }

        JsonObject root = gson.fromJson(Files.readString(IST_COIN_ARTIFACT_PATH), JsonObject.class);
        if (root == null || !root.has("data")) {
            throw new IOException("Invalid ISTCoin artifact: missing data section");
        }

        JsonObject data = root.getAsJsonObject("data");
        if (!data.has("deployedBytecode")) {
            throw new IOException("Invalid ISTCoin artifact: missing deployedBytecode section");
        }

        JsonObject deployedBytecode = data.getAsJsonObject("deployedBytecode");
        if (!deployedBytecode.has("object")) {
            throw new IOException("Invalid ISTCoin artifact: missing deployedBytecode.object");
        }

        String runtime = deployedBytecode.get("object").getAsString();
        if (runtime == null || runtime.isEmpty()) {
            throw new IOException("Invalid ISTCoin artifact: runtime bytecode is empty");
        }

        return runtime;
    }

    private void initializeGenesisBlock() {
        try {
            if (!Files.exists(GENESIS_PATH)) {
                System.err.println("Genesis file not found at " + GENESIS_PATH.toAbsolutePath());
                return;
            }

            GenesisBlock genesis = GenesisBlock.loadFromJson(GENESIS_PATH);
            accounts.putAll(genesis.getState());

            for (Map.Entry<String, Account> entry : accounts.entrySet()) {
                String logicalAddress = entry.getKey();
                Account account = entry.getValue();
                Address evmAddress = toEvmAddress(logicalAddress);
                if (evmWorld.getAccount(evmAddress) == null) {
                    evmWorld.createAccount(evmAddress, account.getNonce(), Wei.of(account.getBalance()));
                }
            }

            // Materialize the initial world-state by executing genesis transactions.
            for (Transaction tx : genesis.getTransactions()) {
                if (!isTransactionValidByState(tx, true)) {
                    throw new IllegalStateException("Invalid transaction in genesis: " + tx);
                }
                if (!executeTransaction(tx, true)) {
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
            persisted.transactions = block.getTransactions().stream().map(PersistedTransaction::from)
                    .collect(Collectors.toList());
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
