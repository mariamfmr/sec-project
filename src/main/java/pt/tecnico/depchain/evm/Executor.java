package pt.tecnico.depchain.evm;

import org.web3j.protocol.Web3j;
import org.web3j.protocol.http.HttpService;
import org.web3j.crypto.Credentials;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.tx.gas.DefaultGasProvider;
import org.web3j.tx.RawTransactionManager;
import org.web3j.tx.TransactionManager;
import org.web3j.tx.response.PollingTransactionReceiptProcessor;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.abi.TypeReference;
import org.web3j.protocol.core.methods.response.EthSendTransaction;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.tuweni.bytes.Bytes;
import org.hyperledger.besu.datatypes.Address;
import org.hyperledger.besu.evm.EvmSpecVersion;
import org.hyperledger.besu.evm.fluent.EVMExecutor;
import org.hyperledger.besu.evm.fluent.SimpleWorld;

public class Executor {
    private final Web3j web3j;
    private final Credentials credentials;
    private final String tokenContractAddress;
    private final TransactionManager transactionManager;
    private final Map<String, BigInteger> depCoinBalances = new ConcurrentHashMap<>();

    public Executor(String rpcUrl, String privateKey, String tokenContractAddress) throws Exception {
        this.web3j = Web3j.build(new HttpService(rpcUrl));
        this.credentials = Credentials.create(privateKey);
        this.tokenContractAddress = tokenContractAddress;
        this.transactionManager = new RawTransactionManager(web3j, credentials);
    }

    public void setDepCoinBalance(String address, BigInteger balance) {
        depCoinBalances.put(address, balance);
    }

    public BigInteger getDepCoinBalance(String address) {
        return depCoinBalances.getOrDefault(address, BigInteger.ZERO);
    }

    // validate and execute transactions
    // handles both native cryptocurrency transfers (DepCoin) and smart contract execution
    public void executeTransaction(Transaction tx) throws Exception {
        // Validate transaction
        BigInteger senderBalance = getDepCoinBalance(tx.getFrom());
        long maxPossibleFee = tx.calculateTransactionFee(tx.getGasLimit());
        if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue() + maxPossibleFee)) < 0) {
            throw new IllegalArgumentException("Insufficient balance");
        }

        long gasUsed = GasMechanism.calculateGasCost(tx.getInput());
        long gasFee = tx.calculateTransactionFee(gasUsed);

        BigInteger transferAmount = BigInteger.valueOf(tx.getValue());
        BigInteger senderNewBalance = senderBalance.subtract(transferAmount).subtract(BigInteger.valueOf(gasFee));
        BigInteger receiverNewBalance = getDepCoinBalance(tx.getTo()).add(transferAmount);

        depCoinBalances.put(tx.getFrom(), senderNewBalance);
        depCoinBalances.put(tx.getTo(), receiverNewBalance);

        System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue()
                + ", gasUsed=" + gasUsed + ", gasFee=" + gasFee);
    }

    public void transferERC20(String from, String to, BigInteger amount) throws Exception {
        List<Type> inputParams = Arrays.asList(
            new org.web3j.abi.datatypes.Address(from),
            new org.web3j.abi.datatypes.Address(to),
            new Uint256(amount));

        Function transferFrom = new Function(
            "transferFrom",
            inputParams,
            Collections.singletonList(new TypeReference<org.web3j.abi.datatypes.Bool>() {}));

        String encodedFunction = FunctionEncoder.encode(transferFrom);
        EthSendTransaction txResponse = transactionManager.sendTransaction(
            DefaultGasProvider.GAS_PRICE,
            DefaultGasProvider.GAS_LIMIT,
            tokenContractAddress,
            encodedFunction,
            BigInteger.ZERO);

        if (txResponse.hasError()) {
            throw new IllegalStateException("ERC-20 transferFrom failed: " + txResponse.getError().getMessage());
        }

        TransactionReceipt receipt = new PollingTransactionReceiptProcessor(web3j, 1000, 30)
            .waitForTransactionReceipt(txResponse.getTransactionHash());
        long gasUsed = GasMechanism.extractGasUsed(receipt, 0L);
        System.out.println("Transferred " + amount + " IST tokens from " + from + " to " + to + ", gasUsed=" + gasUsed);
    }

    public void executeWithBesu(String bytecode, Address sender, Address receiver, SimpleWorld world) {
        try {
            // Create an EVM executor
            var executor = EVMExecutor.evm(EvmSpecVersion.CANCUN);

            // Set the bytecode, sender, receiver, and world state
            executor.code(Bytes.fromHexString(bytecode));
            executor.sender(sender);
            executor.receiver(receiver);
            executor.worldUpdater(world.updater());
            executor.commitWorldState();

            // Example function call (replace with actual function selector)
            executor.callData(Bytes.fromHexString("f1351b93"));
            executor.execute();

            System.out.println("[EVMExecutor] Execution completed successfully.");
        } catch (Exception e) {
            System.err.println("[EVMExecutor] Error during execution: " + e.getMessage());
        }
    }
}