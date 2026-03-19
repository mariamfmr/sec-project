package pt.tecnico.depchain.evm;

import org.web3j.protocol.Web3j;
import org.web3j.protocol.http.HttpService;
import org.web3j.crypto.Credentials;
import org.web3j.tx.gas.DefaultGasProvider;

import java.math.BigInteger;

import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.units.bigints.UInt256;
import org.hyperledger.besu.datatypes.Address;
import org.hyperledger.besu.evm.EvmSpecVersion;
import org.hyperledger.besu.evm.fluent.EVMExecutor;
import org.hyperledger.besu.evm.fluent.SimpleWorld;

public class Executor {
    private final Web3j web3j;
    private final Credentials credentials;
    private final Account accountContract;
    private final ISTCoin tokenContract;

    public Executor(String rpcUrl, String privateKey, String accountContractAddress, String tokenContractAddress) throws Exception {
        this.web3j = Web3j.build(new HttpService(rpcUrl));
        this.credentials = Credentials.create(privateKey);
        this.accountContract = Account.load(accountContractAddress, web3j, credentials, new DefaultGasProvider());
        this.tokenContract = ISTCoin.load(tokenContractAddress, web3j, credentials, new DefaultGasProvider());
    }

    // validate and execute transactions
    // handles both native cryptocurrency transfers (DepCoin) and smart contract execution
    public void executeTransaction(Transaction tx) throws Exception {
        // Validate transaction
        BigInteger senderBalance = accountContract.getBalance(tx.getFrom()).send();
        if (senderBalance.compareTo(BigInteger.valueOf(tx.getValue())) < 0) {
            throw new IllegalArgumentException("Insufficient balance");
        }

        // Deduct gas fee and transfer value
        long gasUsed = GasMechanism.calculateGasCost(""); // Replace with actual data
        long gasFee = tx.calculateTransactionFee(gasUsed);

        accountContract.decreaseBalance(BigInteger.valueOf(tx.getValue() + gasFee)).send();
        accountContract.increaseBalance(BigInteger.valueOf(tx.getValue())).send();

        System.out.println("Transaction executed: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
    }

    public void transferERC20(String from, String to, BigInteger amount) throws Exception {
        tokenContract.transferFrom(from, to, amount).send();
        System.out.println("Transferred " + amount + " IST tokens from " + from + " to " + to);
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