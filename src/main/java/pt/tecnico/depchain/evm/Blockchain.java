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
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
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
import org.hyperledger.besu.evm.worldstate.WorldUpdater;
import pt.tecnico.depchain.membership.Config;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.crypto.CryptoUtils;

/**
 * Represents the blockchain and provides methods for managing blocks, transactions, and state.
 */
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

    // Gson instance for JSON serialization/deserialization
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    private record DeploymentResult(String contractAddress, long gasUsed) {}
    private record ContractCallResult(String returnData, String opcode, long gasUsed) {}

    // Initialize the blockchain with a genesis block that sets up initial account balances and nonces.
    public Blockchain(String id) {
        this.id = id;

        boolean stateLoaded = loadState();
        initializeGenesisBlock(stateLoaded);
    }

    // Get the current nonce for an account
    public synchronized long getAccountNonce(String address) {
        MutableAccount account = evmWorld.getAccount(toEvmAddress(address));
        return account != null ? account.getNonce() : 0L;
    }

    // Retrieves the ID of the replica.
    public String getId() {
        return id;
    }

    // Retrieves the current block number.
    public long getBlockNumber() {
        return blockNumber;
    }

    // Retrieves the hash of the previous block.
    public String getPreviousHash() {
        return previousHash;
    }

    // Get the current blockchain chain
    public List<Block> getChain() {
        return chain;
    }

    // Retrieves the address of a deployed contract by its name.
    public String getDeployedContractAddress(String contractName) {
        return deployedContracts.get(contractName);
    }

    // Checks if an account exists in the blockchain.
    private boolean hasAccount(String logicalAddress) {
        if (logicalAddress == null || logicalAddress.isEmpty()) {
            return false;
        }
        return evmWorld.getAccount(toEvmAddress(logicalAddress)) != null;
    }

    // Retrieves an account.
    private MutableAccount requireAccount(String logicalAddress) {
        MutableAccount account = evmWorld.getAccount(toEvmAddress(logicalAddress));
        if (account == null) {
            throw new IllegalArgumentException("Account not found: " + logicalAddress);
        }
        return account;
    }

    // Retrieves the DepCoin balance of an account.
    protected BigInteger getDepCoinBalance(String address) {
        return requireAccount(address).getBalance().toBigInteger();
    }

    // Sets the DepCoin balance of an account.
    private void setDepCoinBalance(String address, BigInteger balance) {
        MutableAccount account = requireAccount(address);
        account.setBalance(Wei.of(balance));
    }

    // Sets the state of an account, including its balance and nonce.
    private void setAccountState(String logicalAddress, BigInteger balance, long nonce) {
        syncAccountToEvm(logicalAddress, balance, nonce);
        knownAddresses.add(logicalAddress);
    }

    // Synchronizes an account's state with the EVM world.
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
        BigInteger totalFees = BigInteger.ZERO;
        long totalGasUsed = 0;

        // Execute all transactions (now guaranteed to be valid)
        for (Transaction tx : committedBlock.getTransactions()) {
            TxResult result = executeTransaction(tx, false);
            if (result == null) {
                throw new IllegalStateException("Failed to execute transaction in committed block: " + tx);
            }
            txResults.add(result);
            totalGasUsed += result.getGasUsed();
            totalFees = totalFees.add(BigInteger.valueOf(tx.actualFee(result.getGasUsed())));
        }

        String coinbase = committedBlock.getCoinbase();
        BigInteger blockReward = BigInteger.valueOf(2); 
        BigInteger totalReward = blockReward.add(totalFees);
        MutableAccount leaderAccount = requireAccount(coinbase);
        leaderAccount.incrementBalance(Wei.of(totalReward));
        evmWorld.updater().commit();

        chain.add(committedBlock);
        previousHash = committedBlock.getHash();
        blockNumber = committedBlock.getNumber() + 1;
        persistBlock(committedBlock);
        persistState();

        System.out.println("Committed block applied: " + committedBlock.getNumber() +
                " with " + committedBlock.getTransactions().size() + " transactions.");
        return txResults;
    }

    // Executes a transaction, handling transfers, contract creation, and contract calls.
    private TxResult executeTransaction(Transaction tx, boolean genesis) {
        boolean executed = false;
        String returnData = null;
        String opcode = Transaction.RETURN;
        long gasUsed = 0;

        try {
            MutableAccount senderAccount = requireAccount(tx.getFrom());
            long senderNonceBeforeExecution = senderAccount.getNonce();
            senderAccount.setNonce(senderNonceBeforeExecution + 1);

            BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
            long maxPossibleFee = tx.maxFee();
            long upfrontGasCharge = genesis ? 0L : maxPossibleFee;

            if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + upfrontGasCharge)) < 0) {
                throw new IllegalArgumentException("Insufficient balance for max gas exposure");
            }

            if (upfrontGasCharge > 0) {
                senderAccount.decrementBalance(Wei.of(BigInteger.valueOf(upfrontGasCharge)));
            }

            String targetContractAddress = tx.getTo();

            String input = tx.getInput();
            boolean isContractTx = input != null && !input.isEmpty();

            if (!isContractTx) {
                System.out.println("External transfer transaction detected, calculating intrinsic gas cost");
                gasUsed = GasMechanism.calculateGasCost(tx.getInput());
            } else if (tx.getTo() == null || tx.getTo().isEmpty()) {
                System.out.println("Contract creation transaction detected, deploying contract");
                DeploymentResult deployment = deploySmartContract(
                    tx.getInput(),
                    tx.getFrom(),
                    tx.getValue(),
                    tx.getGasLimit(),
                    senderNonceBeforeExecution
                );
                targetContractAddress = deployment.contractAddress();
                gasUsed = deployment.gasUsed();
            } else {
                System.out.println("Contract call transaction detected, executing contract");
                ContractCallResult result = executeSmartContract(
                    tx.getInput(), tx.getFrom(), tx.getTo(), tx.getValue(), tx.getGasLimit()
                );
                returnData = result.returnData();
                opcode = result.opcode();
                gasUsed = result.gasUsed();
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

        return genesis
            ? new TxResult(tx, gasUsed, executed, returnData, opcode, (byte[]) null)
            : new TxResult(tx, gasUsed, executed, returnData, opcode, Membership.getPrivateKey(getId()));
    }

    // Validates a transaction based on the current blockchain state.
    public boolean isTransactionValidByState(Transaction tx, boolean genesisBootstrap) {
        try {
            if (!genesisBootstrap) {
                if (tx.getSignature() == null) {
                    if (!tx.isGenesisTransaction() || !hasAccount(tx.getFrom())) {
                        System.err.println("Unsigned transaction not allowed for sender: " + tx.getFrom());
                        return false;
                    }
                } else {
                    String clientId = Membership.getClientIdFromAddress(tx.getFrom());
                    if (clientId == null) {
                        System.err.println("Unknown client address: " + tx.getFrom());
                        return false;
                    }
                    if (!Membership.isAddressOwnedById(clientId, tx.getFrom())) {
                        System.err.println("Address is not owned by signer identity: " + tx.getFrom());
                        return false;
                    }
                    PublicKey senderPublicKey = Membership.getPublicKey(clientId);
                    if (senderPublicKey == null || !tx.verifySignature(senderPublicKey)) {
                        System.err.println("Invalid signature for transaction sender: " + tx.getFrom());
                        return false;
                    }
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

    // Deploys a smart contract to the blockchain.
    private DeploymentResult deploySmartContract(String initCode,
                                                 String senderAddress,
                                                 long value,
                                                 long gasLimit,
                                                 long senderNonceForContractAddress) {
        Address sender = toEvmAddress(senderAddress);
        Address contractAddress = Address.contractAddress(sender, senderNonceForContractAddress);

        try {
            String normalizedInitCode = CryptoUtils.normalizeHex(initCode);
            if ("0x".equalsIgnoreCase(normalizedInitCode)) {
                throw new IllegalArgumentException("Contract creation input must contain init bytecode");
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

    // Executes a smart contract call on the blockchain.
    private ContractCallResult executeSmartContract(
        String callData, String senderAddress, String contractAddress, long value, long gasLimit
    ) {
        Address sender = toEvmAddress(senderAddress);
        Address contract = toEvmAddress(contractAddress);
        MutableAccount contractAccount = evmWorld.getAccount(contract);

        // Client requests use a fixed public address. During bootstrap, CREATE may materialize
        // the contract at a deterministic derived address. Route calls to the deployed contract.
        if (contractAccount == null && contractAddress.equalsIgnoreCase(Config.getContractAddress())) {
            String deployedIstCoin = deployedContracts.get("ISTCoin");
            if (deployedIstCoin != null && !deployedIstCoin.isEmpty()) {
                Address deployedAddress = toEvmAddress(deployedIstCoin);
                MutableAccount deployedAccount = evmWorld.getAccount(deployedAddress);
                if (deployedAccount != null) {
                    contract = deployedAddress;
                    contractAccount = deployedAccount;
                }
            }
        }

        if (contractAccount == null) {
            throw new IllegalStateException("Contract not deployed at address: " + contractAddress);
        }

        try {
            GasUsageTracer gasTracer = new GasUsageTracer();
            WorldUpdater worldUpdater = evmWorld.updater();

            EVMExecutor evm = EVMExecutor.evm(EvmSpecVersion.CANCUN)
                .messageFrameType(MessageFrame.Type.MESSAGE_CALL)
                .sender(sender)
                .receiver(contract)
                .contract(contract)
                .code(contractAccount.getCode())
                .callData(Bytes.fromHexString(CryptoUtils.normalizeHex(callData)))
                .ethValue(Wei.of(value))
                .gas(gasLimit)
                .tracer(gasTracer)
                .worldUpdater(worldUpdater)
                .commitWorldState(false);

            evm.execute();
            gasTracer.ensureSuccessful("Contract execution");
            long gasUsed = gasTracer.gasUsed();
            String returnData = gasTracer.outputDataHex();
            worldUpdater.commit();

            System.out.println("[EVMExecutor] Contract call executed successfully for " + contractAddress);
            return new ContractCallResult(returnData, Transaction.RETURN, gasUsed);
        } catch (Exception e) {
            System.err.println("Contract execution failed: " + e.getMessage());
            return new ContractCallResult(null, Transaction.REVERT, gasLimit);
        }
    }

    private static final class GasUsageTracer implements OperationTracer {
        private long initialGas = -1L;
        private long finalGas = -1L;
        private MessageFrame.State topLevelFinalState = null;
        private Bytes topLevelOutput = Bytes.EMPTY;
        private boolean sawTopLevelRevertOpcode = false;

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
                topLevelOutput = frame.getOutputData();
            }
        }

        @Override
        public void tracePreExecution(MessageFrame frame) {
            // `require` compiles to REVERT (0xfd). Mark it at top-level message call depth
            // so failed calls are surfaced as REVERT in TxResult.
            if ((frame.getDepth() == 0 || frame.getDepth() == 1)
                && frame.getCurrentOperation() != null
                && frame.getCurrentOperation().getOpcode() == 0xfd) {
                sawTopLevelRevertOpcode = true;
            }
        }

        void ensureSuccessful(String operation) {
            if (sawTopLevelRevertOpcode) {
                throw new IllegalStateException(operation + " failed with REVERT opcode");
            }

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

        String outputDataHex() {
            return topLevelOutput == null ? "0x" : topLevelOutput.toHexString();
        }

        private boolean isTopLevelFrame(MessageFrame frame) {
            return frame.getDepth() == 0 || frame.getMessageStackSize() <= 1;
        }
    }

    // Converts a logical address to an EVM address.
    private Address toEvmAddress(String logicalAddress) {
        if (logicalAddress == null || logicalAddress.isEmpty()) {
            throw new IllegalArgumentException("Address cannot be null or empty");
        }

        String canonicalInput = logicalAddress.trim();
        String mappedId = Membership.getIdFromAddress(canonicalInput);
        if (mappedId != null) {
            String canonicalAddress = Membership.getCanonicalAddress(mappedId);
            if (canonicalAddress != null && !canonicalAddress.isEmpty()) {
                canonicalInput = canonicalAddress;
            }
        }

        String raw = canonicalInput;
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
            throw new IllegalStateException("Failed to convert address to EVM address: " + canonicalInput, e);
        }
    }

    private String loadIstCoinRuntimeCode() throws IOException {
        if (!Files.exists(Config.getIstCoinArtifactPath())) {
            throw new IOException("ISTCoin artifact file not found: " + Config.getIstCoinArtifactPath().toAbsolutePath());
        }

        JsonObject root = gson.fromJson(Files.readString(Config.getIstCoinArtifactPath()), JsonObject.class);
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

    // Loads the runtime bytecode of the ISTCoin contract and blockchain state from its artifact file.
    private boolean loadState() {
        if (!Files.exists(Config.getStatePath())) {
            System.err.println("[Blockchain] State file not found. Starting with a fresh state.");
            return false;
        }

        try {
            String json = Files.readString(Config.getStatePath());
            JsonObject root = gson.fromJson(json, JsonObject.class);
            Map<String, Account> state = new HashMap<>();
            boolean hasUninitializedIstCoinSnapshot = false;

            if (root != null) {
                if (root.has("blockNumber")) {
                    blockNumber = root.get("blockNumber").getAsLong();
                    System.out.println("[Blockchain] Loaded block number: " + blockNumber);
                } else {
                    System.err.println("[Blockchain] Block number not found in state file. Defaulting to 0.");
                    blockNumber = 0;
                }

                if (root.has("previousHash")) {
                    previousHash = root.get("previousHash").getAsString();
                    System.out.println("[Blockchain] Loaded previous hash: " + previousHash);
                } else {
                    System.err.println("[Blockchain] Previous hash not found in state file. Defaulting to 0.");
                    previousHash = "0";
                }

                for (Map.Entry<String, com.google.gson.JsonElement> entry : root.entrySet()) {
                    String address = entry.getKey();
                    if (address.equals("blockNumber") || address.equals("previousHash")) {
                        continue; 
                    }

                    JsonObject accountJson = entry.getValue().getAsJsonObject();
                    BigInteger balance = new BigInteger(accountJson.get("balance").getAsString());
                    long nonce = accountJson.has("nonce") ? accountJson.get("nonce").getAsLong() : 0L;

                    if (accountJson.has("storage") && accountJson.get("storage").isJsonObject()) {
                        Map<String, String> storage = new HashMap<>();
                        JsonObject storageJson = accountJson.getAsJsonObject("storage");
                        for (Map.Entry<String, com.google.gson.JsonElement> storageEntry : storageJson.entrySet()) {
                            storage.put(storageEntry.getKey(), storageEntry.getValue().getAsString());
                        }
                        String code =
                            accountJson.has("code") && !accountJson.get("code").isJsonNull()
                                ? accountJson.get("code").getAsString()
                                : null;
                        state.put(address, new ContractAccount(address, balance, nonce, code, storage));

                        if (code != null && !code.isEmpty()) {
                            deployedContracts.putIfAbsent("ISTCoin", address);
                        }

                        if (address.equalsIgnoreCase(Config.getContractAddress()) && storage.isEmpty()) {
                            hasUninitializedIstCoinSnapshot = true;
                        }
                    } else {
                        state.put(address, new Account(address, balance, nonce));
                    }
                }
            }

            // Older snapshots can contain the contract account without constructor-initialized storage.
            // Ignore such snapshots and rebuild deterministic state from genesis instead.
            if (hasUninitializedIstCoinSnapshot) {
                System.err.println("[Blockchain] Ignoring stale state snapshot with empty ISTCoin storage; bootstrapping from genesis.");
                return false;
            }

            for (Map.Entry<String, Account> entry : state.entrySet()) {
                String address = entry.getKey();
                Account account = entry.getValue();
                if (account instanceof ContractAccount contract) {
                    Address evmAddress = toEvmAddress(address);
                    MutableAccount evmAccount = evmWorld.getAccount(evmAddress);
                    if (evmAccount == null) {
                        evmAccount = evmWorld.createAccount(evmAddress, contract.getNonce(), Wei.of(contract.getBalance()));
                    } else {
                        evmAccount.setBalance(Wei.of(contract.getBalance()));
                        evmAccount.setNonce(contract.getNonce());
                    }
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

            // Ensure the ISTCoin contract is deployed
            if (!deployedContracts.containsKey("ISTCoin")) {
                String istCoinAddress = Config.getContractAddress();
                deployedContracts.put("ISTCoin", istCoinAddress);
                System.out.println("[Blockchain] ISTCoin contract reloaded at address: " + istCoinAddress);
            }

            System.out.println("[Blockchain] State loaded from file.");
            return true;
        } catch (IOException e) {
            System.err.println("Failed to load state: " + e.getMessage());
            return false;
        }
    }

    // Initializes the genesis block and sets up the initial state.
    private void initializeGenesisBlock(boolean stateLoaded) {
        try {
            if (!Files.exists(Config.getGenesisPath())) {
                System.err.println("Genesis file not found at " + Config.getGenesisPath().toAbsolutePath());
                return;
            }
            
            if (stateLoaded) {
                if (chain.isEmpty()) {
                    long headNumber = Math.max(0L, blockNumber - 1L);
                    String headHash = (previousHash == null || previousHash.isEmpty()) ? "0" : previousHash;
                    String headPrevHash = "0";
                    chain.add(new Block(headNumber, headHash, headPrevHash, List.of(), Membership.getAddress(id)));
                }
                System.out.println("[Blockchain] State already loaded. Skipping genesis initialization.");
                return;
            }

            GenesisBlock genesis = GenesisBlock.loadFromJson(Config.getGenesisPath());
            for (Map.Entry<String, Account> entry : genesis.getState().entrySet()) {
                String logicalAddress = entry.getKey();

                if (hasAccount(logicalAddress)) {
                    knownAddresses.add(logicalAddress);
                    continue;
                }

                Account account = entry.getValue();
                if (account instanceof ContractAccount contract) {
                    Address evmAddress = toEvmAddress(logicalAddress);
                    MutableAccount evmAccount = evmWorld.getAccount(evmAddress);
                    if (evmAccount == null) {
                        evmAccount = evmWorld.createAccount(evmAddress, contract.getNonce(), Wei.of(contract.getBalance()));
                    } else {
                        evmAccount.setBalance(Wei.of(contract.getBalance()));
                        evmAccount.setNonce(contract.getNonce());
                    }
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

            // Genesis contains the ISTCoin deployment tx; execute it during fresh bootstrap so
            // constructor fields (name/symbol/totalSupply) are initialized in storage.
            if (!stateLoaded) {
                for (Transaction tx : genesis.getTransactions()) {
                    if (tx.getInput() != null && !tx.getInput().isEmpty() && (tx.getTo() == null || tx.getTo().isEmpty())) {
                        TxResult bootstrapResult = executeTransaction(tx, true);
                        if (!bootstrapResult.getExecuted()) {
                            throw new IllegalStateException("Failed to execute genesis contract bootstrap transaction");
                        }
                    }
                }
            }

            if (chain.isEmpty()) {
                Block genesisBlock = genesis.GenesisToBlock();
                chain.add(genesisBlock);
                previousHash = genesisBlock.getHash();
                blockNumber = genesisBlock.getNumber() + 1;
            }

            System.out.println("Genesis block loaded with " + genesis.getState().size() + " accounts.");
        } catch (Exception e) {
            System.err.println("Failed to initialize genesis block: " + e.getMessage());
        }
    }

    // Persists a block to the blockchain storage.
    private void persistBlock(Block block) {
        try {
            Files.createDirectories(Config.getBlockchainPath());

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
            Path filePath = Config.getBlockchainPath().resolve("block-" + block.getNumber() + ".json");
            Files.writeString(filePath, gson.toJson(persisted));
        } catch (IOException e) {
            System.err.println("Failed to persist block: " + e.getMessage());
        }
    }

    // Persists the current blockchain state to a file.
    private void persistState() {
        Map<String, Object> state = new HashMap<>();
        state.put("blockNumber", blockNumber); 
        state.put("previousHash", previousHash);
        for (String address : knownAddresses) {
            MutableAccount account = evmWorld.getAccount(toEvmAddress(address));
            if (account != null) {
                BigInteger balance = account.getBalance().toBigInteger();
                long nonce = account.getNonce();
                if (account.getCode() != null && !account.getCode().isEmpty()) {
                    Map<String, String> storage = new HashMap<>();
                    for (Map.Entry<UInt256, UInt256> entry : account.getUpdatedStorage().entrySet()) {
                        if (!UInt256.ZERO.equals(entry.getValue())) {
                            storage.put(entry.getKey().toHexString(), entry.getValue().toHexString());
                        }
                    }
                    // Runtime code is loaded from artifact during loadState; persist storage values.
                    state.put(address, new ContractAccount(address, balance, nonce, null, storage));
                } else {
                    state.put(address, new Account(address, balance, nonce));
                }
            }
        }

        try {
            Files.writeString(Config.getStatePath(), gson.toJson(state));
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
