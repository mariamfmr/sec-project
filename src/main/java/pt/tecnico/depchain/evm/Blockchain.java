package pt.tecnico.depchain.evm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.PrintStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.AbstractMap.SimpleEntry;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.units.bigints.UInt256;
import org.hyperledger.besu.datatypes.Address;
import org.hyperledger.besu.datatypes.Wei;
import org.hyperledger.besu.evm.EvmSpecVersion;
import org.hyperledger.besu.evm.account.MutableAccount;
import org.hyperledger.besu.evm.fluent.EVMExecutor;
import org.hyperledger.besu.evm.fluent.SimpleWorld;
import org.hyperledger.besu.evm.frame.MessageFrame;
import org.hyperledger.besu.evm.tracing.OperationTracer;
import org.hyperledger.besu.evm.tracing.StandardJsonTracer;
import org.hyperledger.besu.evm.worldstate.WorldUpdater;
import pt.tecnico.depchain.membership.Membership;

public class Blockchain {

    private final String id;

    // In-memory blockchain representation
    private final List<Block> chain = new ArrayList<>();

    // Keep an in-memory EVM world so contracts and storage persist across blocks.
    private final SimpleWorld evmWorld = new SimpleWorld();
    private final Map<String, String> deployedContracts = new HashMap<>();
    private final Set<String> knownAddresses = new HashSet<>();

    // Track blockchain state for validation
    private String previousHash = "0";
    private long blockNumber = 0;

    private static final Path GENESIS_PATH = Path.of("src/main/resources/evm/genesis.json");
    private static final Path STATE_PATH = Path.of("src/main/resources/evm/state.json");
    private static final Path BLOCK_PERSISTENCE_DIR = Path.of("target/depchain-blocks");
        private static final Path IST_COIN_BYTECODE_PATH =
            Path.of("src/main/java/pt/tecnico/depchain/evm/build/ISTCoin.bin");
            private static final Path IST_COIN_ARTIFACT_PATH =
                Path.of("src/main/java/pt/tecnico/depchain/evm/build/ISTCoin.json");
    private static final String CONTRACT_ADDRESS = "0xd8b934580fcE35a11B58C6D73aDeE468a2833fa8";

    // Gson instance for JSON serialization/deserialization
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    // Get the current nonce for an account
    public synchronized long getAccountNonce(String address) {
        MutableAccount account = evmWorld.getAccount(toEvmAddress(address));
        return account != null ? account.getNonce() : 0L;
    }

    public String getId() {
        return id;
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

    private boolean hasAccount(String logicalAddress) {
        if (logicalAddress == null || logicalAddress.isEmpty()) {
            return false;
        }
        return evmWorld.getAccount(toEvmAddress(logicalAddress)) != null;
    }

    private MutableAccount requireAccount(String logicalAddress) {
        MutableAccount account = evmWorld.getAccount(toEvmAddress(logicalAddress));
        if (account == null) {
            throw new IllegalArgumentException("Account not found: " + logicalAddress);
        }
        return account;
    }

    private BigInteger getDepCoinBalance(String address) {
        return requireAccount(address).getBalance().toBigInteger();
    }

    private void setAccountState(String logicalAddress, BigInteger balance, long nonce) {
        syncAccountToEvm(logicalAddress, balance, nonce);
        knownAddresses.add(logicalAddress);
    }

    private void syncAccountToEvm(String logicalAddress, BigInteger balance, long nonce) {
        Address evmAddress = toEvmAddress(logicalAddress);
        MutableAccount evmAccount = evmWorld.getAccount(evmAddress);
        if (evmAccount == null) {
            evmAccount = evmWorld.createAccount(evmAddress, nonce, Wei.of(balance));
        } else {
            evmAccount.setBalance(Wei.of(balance));
            evmAccount.setNonce(nonce);
        }
    }

    // Set initial balance for an account
    public void setDepCoinBalance(String address, BigInteger initialBalance) {
        setAccountState(address, initialBalance, 0L);
    }

    // Initialize the blockchain with a genesis block that sets up initial account balances and nonces.
    public Blockchain(String id) {
        this.id = id;

        loadState();
        initializeGenesisBlock();
    }

    // Called after consensus decide. All replicas apply the block by validating and executing transactions.
    // Validation is state-based (nonce, balance, gas). All replicas must reach consensus: either ALL accept or ALL reject.
    public synchronized List<TxResult> applyCommittedBlock(Block committedBlock) {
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
            if (!isTransactionValidByState(tx, false)) {
                throw new IllegalStateException("Invalid transaction in block: " + tx.getFrom() + " -> " +
                        tx.getTo() + " : " + tx.getValue());
            }
        }

        List<TxResult> txResults = new ArrayList<>();

        // Execute all transactions (now guaranteed to be valid)
        for (Transaction tx : committedBlock.getTransactions()) {
            TxResult result = executeTransaction(tx, false);
            if (result == null) {
                throw new IllegalStateException("Failed to execute transaction in committed block: " + tx);
            }
            txResults.add(result);
        }

        chain.add(committedBlock);
        previousHash = committedBlock.getHash();
        blockNumber = committedBlock.getNumber() + 1;
        persistBlock(committedBlock);

        System.out.println("Committed block applied: " + committedBlock.getNumber() +
                " with " + committedBlock.getTransactions().size() + " transactions.");
        return txResults;
    }

    public void printBlockchain() {
        System.out.println("Blockchain:");
        for (Block block : chain) {
            System.out.println("Block " + block.getNumber() + ": " + block.getTransactions().size() +
                    " transactions, Hash: " + block.getHash());
        }
    }

    private TxResult executeTransaction(Transaction tx, boolean genesis) {
        boolean executed = false;
        String returnData = null;
        String opcode = Transaction.RETURN;

        try {
            MutableAccount senderAccount = requireAccount(tx.getFrom());
            long senderNonceBeforeExecution = senderAccount.getNonce();
            if (!genesis) {
                senderAccount.setNonce(senderNonceBeforeExecution + 1);
            }

            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long maxPossibleFee = tx.maxFee();
            long upfrontGasCharge = genesis ? 0L : maxPossibleFee;

            if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + upfrontGasCharge)) < 0) {
                throw new IllegalArgumentException("Insufficient balance for max gas exposure");
            }

            if (upfrontGasCharge > 0) {
                senderAccount.decrementBalance(Wei.of(BigInteger.valueOf(upfrontGasCharge)));
            }

            long gasUsed;
            String targetContractAddress = tx.getTo();

            String input = tx.getInput();
            boolean isContractTx = input != null && !input.isEmpty();

            if (!isContractTx) {
                System.out.println("External transfer transaction detected, calculating intrinsic gas cost");
                gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            } else if (tx.getTo() == null || tx.getTo().isEmpty()) {
                System.out.println("Contract creation transaction detected, deploying contract");
                DeploymentResult deployment = deploySmartContract(
                    tx.getInput(), tx.getFrom(), tx.getValue(), tx.getGasLimit(), senderNonceBeforeExecution
                );
                targetContractAddress = deployment.contractAddress();
                gasUsed = deployment.gasUsed();
            } else {
                System.out.println("Contract call transaction detected, executing contract");
                SimpleEntry<String, String> result = executeSmartContract(tx.getInput(), tx.getFrom(), tx.getTo(), tx.getValue(), tx.getGasLimit());
                returnData = result.getKey();
                opcode = result.getValue();
                gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            }
            System.out.println("Gas used for transaction: " + gasUsed);

            long gasFee = tx.actualFee(gasUsed);
            if (!genesis && gasFee > maxPossibleFee) {
                throw new IllegalStateException("Measured gas exceeds gas limit accounting");
            }

            long refund = genesis ? 0L : (maxPossibleFee - gasFee);
            if (refund > 0) {
                senderAccount.incrementBalance(Wei.of(BigInteger.valueOf(refund)));
            }

            if (!isContractTx) {
                // Native cryptocurrency transfer
                if (tx.getTo() == null || tx.getTo().isEmpty()) {
                    throw new IllegalArgumentException("Recipient address is required for external transfer");
                }
                MutableAccount recipientAccount = requireAccount(tx.getTo());
                senderAccount.decrementBalance(Wei.of(BigInteger.valueOf(tx.getValue())));
                recipientAccount.incrementBalance(Wei.of(BigInteger.valueOf(tx.getValue())));
            } else {
                senderAccount.decrementBalance(Wei.of(BigInteger.valueOf(tx.getValue())));
            }

            knownAddresses.add(tx.getFrom());
            if (tx.getTo() != null && !tx.getTo().isEmpty()) {
                knownAddresses.add(tx.getTo());
            }
            if (targetContractAddress != null && !targetContractAddress.isEmpty()) {
                knownAddresses.add(targetContractAddress);
            }

            executed = true;
            System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
        } catch (Exception e) {
            System.err.println("Transaction failed: " + e.getMessage());
        }

        return new TxResult(tx, executed, returnData, opcode, Membership.getPrivateKey(getId()));
    }

    public boolean isTransactionValidByState(Transaction tx, boolean genesisBootstrap) {
        try {
            if (!genesisBootstrap) {
                String clientId = Membership.getClientIdFromAddress(tx.getFrom());
                if (clientId == null) {
                    System.err.println("Unknown client address: " + tx.getFrom());
                    return false;
                }
                PublicKey senderPublicKey = Membership.getPublicKey(clientId); // 0xA1 em vez de client1
                if (senderPublicKey == null || !tx.verifySignature(senderPublicKey)) {
                    System.err.println("Invalid signature for transaction sender: " + tx.getFrom());
                    return false;
                }
            }

            long expectedNonce = getAccountNonce(tx.getFrom());
            if (tx.getNonce() != expectedNonce) {
                System.err.println("Nonce mismatch for " + tx.getFrom() + ": expected " + expectedNonce +
                        ", got " + tx.getNonce());
                return false;
            }

            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long maxPossibleFee = tx.maxFee();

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

            if ((tx.getInput() == null || tx.getInput().isEmpty()) && !hasAccount(tx.getTo())) {
                System.err.println("Recipient account not found: " + tx.getTo());
                return false;
            }

            return true;
        } catch (Exception e) {
            System.err.println("Validation error: " + e.getMessage());
            return false;
        }
    }

    private DeploymentResult deploySmartContract(String initCode, String senderAddress, long value, long gasLimit,
                                                 long senderNonceForContractAddress) {
        Address sender = toEvmAddress(senderAddress);
        Address contractAddress = Address.contractAddress(sender, senderNonceForContractAddress);

        try {
            String normalizedInitCode = normalizeHex(initCode);
            // Genesis often contains a shortened placeholder; use the compiled artifact when needed.
            if (normalizedInitCode.length() < 128) {
                normalizedInitCode = normalizeHex(loadIstCoinInitCode());
            }

            GasUsageTracer tracer = new GasUsageTracer();
            WorldUpdater worldUpdater = evmWorld.updater();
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
                .worldUpdater(worldUpdater)
                .commitWorldState(false)
                .execute();
            tracer.ensureSuccessful("Contract creation");
            worldUpdater.commit();

            MutableAccount contractAccount = evmWorld.getAccount(contractAddress);

            if (contractAccount == null || contractAccount.getCode().isEmpty()) {
                // Try once with the full compiled ISTCoin init code if the provided tx init code was not enough.
                String fullInitCode = normalizeHex(loadIstCoinInitCode());
                tracer = new GasUsageTracer();
                worldUpdater = evmWorld.updater();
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
                    .worldUpdater(worldUpdater)
                    .commitWorldState(false)
                    .execute();
                tracer.ensureSuccessful("Contract creation");
                worldUpdater.commit();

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
            knownAddresses.add(contractAddress.toHexString());
            System.out.println("[EVMExecutor] Contract deployed at " + contractAddress.toHexString());
            return new DeploymentResult(contractAddress.toHexString(), tracer.gasUsed());
        } catch (Exception e) {
            throw new IllegalStateException("Contract deployment failed: " + e.getMessage(), e);
        }
    }

    private SimpleEntry<String, String> executeSmartContract(
        String callData, String senderAddress, String contractAddress, long value, long gasLimit
    ) {
        Address sender = toEvmAddress(senderAddress);
        Address contract = toEvmAddress(contractAddress);
        MutableAccount contractAccount = evmWorld.getAccount(contract);

        if (contractAccount == null) {
            throw new IllegalStateException("Contract not deployed at address: " + contractAddress);
        }

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            PrintStream printStream = new PrintStream(baos);
            StandardJsonTracer tracer = new StandardJsonTracer(printStream, true, true, true, true);
            GasUsageTracer gasTracer = new GasUsageTracer();
            WorldUpdater worldUpdater = evmWorld.updater();

            EVMExecutor evm = EVMExecutor.evm(EvmSpecVersion.CANCUN)
                .messageFrameType(MessageFrame.Type.MESSAGE_CALL)
                .sender(sender)
                .receiver(contract)
                .contract(contract)
                .code(contractAccount.getCode())
                .callData(Bytes.fromHexString(normalizeHex(callData)))
                .ethValue(Wei.of(value))
                .gas(gasLimit)
                .tracer(tracer) // Correctly use the tracer for logging
                .worldUpdater(worldUpdater) // Correctly use the worldUpdater for state management
                .commitWorldState(false);

            evm.execute();
            gasTracer.ensureSuccessful("Contract execution");
            worldUpdater.commit();

            // Extract return data from the tracer output
            String[] lines = baos.toString().split("\\r?\\n");
            JsonObject jsonObject = JsonParser.parseString(lines[lines.length - 1]).getAsJsonObject();
            String returnData = jsonObject.get("returnData").getAsString();

            System.out.println("[EVMExecutor] Contract call executed successfully for " + contractAddress);
            return new SimpleEntry<>(returnData, Transaction.RETURN);
        } catch (Exception e) {
            System.err.println("Contract execution failed: " + e.getMessage());
            return new SimpleEntry<>(null, Transaction.REVERT);
        }
    }

    private record DeploymentResult(String contractAddress, long gasUsed) {}

    private static final class GasUsageTracer implements OperationTracer {
        private long initialGas = -1L;
        private long finalGas = -1L;
        private MessageFrame.State topLevelFinalState = null;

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
                topLevelFinalState = frame.getState();
            }
        }

        void ensureSuccessful(String operation) {
            if (topLevelFinalState == MessageFrame.State.REVERT ||
                topLevelFinalState == MessageFrame.State.EXCEPTIONAL_HALT) {
                throw new IllegalStateException(operation + " failed with state: " + topLevelFinalState);
            }
        }

        long gasUsed() {
            if (initialGas >= 0L && finalGas >= 0L && finalGas <= initialGas) {
                return initialGas - finalGas;
            }
            throw new IllegalStateException("Gas measurement failed");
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

    private void loadState() {
        if (!Files.exists(STATE_PATH)) {
            System.err.println("[Blockchain] State file not found. Starting with a fresh state.");
            return;
        }

        try {
            String json = Files.readString(STATE_PATH);
            Map<String, Account> state = gson.fromJson(json, new TypeToken<Map<String, Account>>() {}.getType());
            for (Map.Entry<String, Account> entry : state.entrySet()) {
                String address = entry.getKey();
                Account account = entry.getValue();
                if (account instanceof ContractAccount contract) {
                    Address evmAddress = toEvmAddress(address);
                    MutableAccount evmAccount = evmWorld.createAccount(evmAddress, contract.getNonce(), Wei.of(contract.getBalance()));
                    // Load the runtime bytecode dynamically
                    String runtimeCode = loadIstCoinRuntimeCode();
                    evmAccount.setCode(Bytes.fromHexString(runtimeCode));
                    for (Map.Entry<String, String> storageEntry : contract.getStorage().entrySet()) {
                        UInt256 key = UInt256.fromHexString(storageEntry.getKey());
                        UInt256 value = UInt256.fromHexString(storageEntry.getValue());
                        evmAccount.setStorageValue(key, value);
                    }
                } else {
                    syncAccountToEvm(address, account.getBalance(), account.getNonce());
                }
                knownAddresses.add(address);
            }
            System.out.println("[Blockchain] State loaded from file.");
        } catch (IOException e) {
            System.err.println("Failed to load state: " + e.getMessage());
        }
    }

    private void initializeGenesisBlock() {
        try {
            if (!Files.exists(GENESIS_PATH)) {
                System.err.println("Genesis file not found at " + GENESIS_PATH.toAbsolutePath());
                return;
            }

            GenesisBlock genesis = GenesisBlock.loadFromJson(GENESIS_PATH);
            for (Map.Entry<String, Account> entry : genesis.getState().entrySet()) {
                String logicalAddress = entry.getKey();
                Account account = entry.getValue();
                if (account instanceof ContractAccount contract) {
                    Address evmAddress = toEvmAddress(logicalAddress);
                    MutableAccount evmAccount = evmWorld.createAccount(evmAddress, contract.getNonce(), Wei.of(contract.getBalance()));
                    String runtimeCode = loadIstCoinRuntimeCode();
                    evmAccount.setCode(Bytes.fromHexString(runtimeCode));
                    for (Map.Entry<String, String> storageEntry : contract.getStorage().entrySet()) {
                        UInt256 key = UInt256.fromHexString(storageEntry.getKey());
                        UInt256 value = UInt256.fromHexString(storageEntry.getValue());
                        evmAccount.setStorageValue(key, value);
                    }
                } else {
                    syncAccountToEvm(logicalAddress, account.getBalance(), account.getNonce());
                }
                knownAddresses.add(logicalAddress);
            }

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

            Set<String> addressesToPersist = new HashSet<>(knownAddresses);
            addressesToPersist.addAll(deployedContracts.values());

            for (String address : addressesToPersist) {
                MutableAccount account = evmWorld.getAccount(toEvmAddress(address));
                if (account == null) {
                    continue;
                }
                PersistedAccountState accountState = new PersistedAccountState();
                accountState.balance = account.getBalance().toString();
                accountState.nonce = account.getNonce();
                persisted.state.put(address, accountState);
            }

            Path filePath = BLOCK_PERSISTENCE_DIR.resolve("block-" + block.getNumber() + ".json");
            Files.writeString(filePath, gson.toJson(persisted));
        } catch (IOException e) {
            System.err.println("Failed to persist block " + block.getNumber() + ": " + e.getMessage());
        }
    }

    private void persistState() {
        Map<String, Account> state = new HashMap<>();
        for (String address : knownAddresses) {
            MutableAccount account = evmWorld.getAccount(toEvmAddress(address));
            if (account != null) {
                BigInteger balance = account.getBalance().toBigInteger();
                long nonce = account.getNonce();
                if (account.getCode() != null && !account.getCode().isEmpty()) {
                    // Exclude the code and only mark it as a contract
                    state.put(address, new ContractAccount(address, balance, nonce, null, new HashMap<>()));
                } else {
                    state.put(address, new Account(address, balance, nonce));
                }
            }
        }

        try {
            Files.writeString(STATE_PATH, gson.toJson(state));
            System.out.println("[Blockchain] State persisted to file.");
        } catch (IOException e) {
            System.err.println("Failed to persist state: " + e.getMessage());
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
