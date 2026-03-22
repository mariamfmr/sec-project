package pt.tecnico.depchain.client;

import java.io.Closeable;
import java.math.BigInteger;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Scanner;
import pt.tecnico.depchain.evm.ContractTransaction;
import pt.tecnico.depchain.evm.ExternalTransaction;
import pt.tecnico.depchain.evm.Transaction;

public class BlockchainClient implements Closeable {

    private final String selfAddress;
    private final KeyPair keyPair;
    private final DepChainClient depChainClient;
    private final long gasPrice = 10;

    private final Map<String, Long> nonceTracker = new HashMap<>();

    public BlockchainClient(String selfAddress, KeyPair keyPair, DepChainClient depChainClient) {
        this.selfAddress = selfAddress;
        this.keyPair = keyPair;
        this.depChainClient = depChainClient;
        this.nonceTracker.put(selfAddress, 0L); // Initialize nonce for the client
    }

    private synchronized long getNextNonce(String address) {
        long currentNonce = nonceTracker.getOrDefault(address, 0L);
        nonceTracker.put(address, currentNonce + 1);
        return currentNonce;
    }

    private long getUserGasLimit() {
        Scanner scanner = new Scanner(System.in);
        System.out.print("Enter gas limit for the transaction: ");
        while (true) {
            try {
                long gasLimit = Long.parseLong(scanner.nextLine());
                if (gasLimit > 0) {
                    return gasLimit;
                } else {
                    System.out.print("Gas limit must be greater than 0. Try again: ");
                }
            } catch (NumberFormatException e) {
                System.out.print("Invalid input. Enter a valid gas limit: ");
            }
        }
    }

    // ------------------------------- EXTERNAL TRANSACTIONS -------------------------------
    public void executeExternal(String receiver, BigInteger amount) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            ExternalTransaction transaction = ExternalTransaction.create(
                selfAddress, receiver, 0L, gasLimit, gasPrice, amount, nonce, keyPair
            );

            // Serialize and send the transaction using DepChainClient
            String encodedTransaction = ClientRequest.encodeTransaction(transaction);
            String requestId = depChainClient.append(encodedTransaction, 15_000);
            System.out.println("[BlockchainClient] DepCoin transfer request sent. Request ID: " + requestId);
        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating ExternalTransaction: " + e.getMessage());
        }
    }

    // ------------------------------- CONTRACT TRANSACTIONS -------------------------------
    public String name(String contractAddress) {
        return callContractFunction(contractAddress, "06fdde03", List.of());
    }

    public String symbol(String contractAddress) {
        return callContractFunction(contractAddress, "95d89b41", List.of());
    }

    public BigInteger decimals(String contractAddress) {
        String result = callContractFunction(contractAddress, "313ce567", List.of());
        return result != null ? new BigInteger(result) : null;
    }

    public BigInteger totalSupply(String contractAddress) {
        String result = callContractFunction(contractAddress, "18160ddd", List.of());
        return result != null ? new BigInteger(result) : null;
    }

    public BigInteger balanceOf(String contractAddress, String owner) {
        String paddedOwner = padHexStringTo256Bit(owner);
        String result = callContractFunction(contractAddress, "70a08231", List.of(paddedOwner));
        return result != null ? new BigInteger(result) : null;
    }

    public void transfer(String contractAddress, String receiver, BigInteger amount) {
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(amount.toString(16));
        long gasLimit = getUserGasLimit();
        executeContractFunction(contractAddress, "a9059cbb", List.of(paddedReceiver, paddedAmount));
    }

    public void transferFrom(String contractAddress, String sender, String receiver, BigInteger amount) {
        String paddedSender = padHexStringTo256Bit(sender);
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(amount.toString(16));
        executeContractFunction(contractAddress, "23b872dd", List.of(paddedSender, paddedReceiver, paddedAmount));
    }

    public void approve(String contractAddress, String spender, BigInteger amount) {
        String paddedSpender = padHexStringTo256Bit(spender);
        String paddedAmount = padHexStringTo256Bit(amount.toString(16));
        executeContractFunction(contractAddress, "095ea7b3", List.of(paddedSpender, paddedAmount));
    }

    public BigInteger allowance(String contractAddress, String owner, String spender) {
        String paddedOwner = padHexStringTo256Bit(owner);
        String paddedSpender = padHexStringTo256Bit(spender);
        String result = callContractFunction(contractAddress, "dd62ed3e", List.of(paddedOwner, paddedSpender));
        return result != null ? new BigInteger(result) : null;
    }

    // ------------------------------- CONTRACT FUNCTION HELPERS -------------------------------
    private String callContractFunction(String contractAddress, String funcSelector, List<String> args) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            String encodedArgs = encodeArguments(funcSelector, args);
            ContractTransaction transaction = ContractTransaction.create(
                selfAddress, contractAddress, 0L, gasLimit, gasPrice, encodedArgs, nonce, keyPair
            );

            // Serialize and send the transaction using DepChainClient
            String encodedTransaction = ClientRequest.encodeTransaction(transaction);
            String requestId = depChainClient.append(encodedTransaction, 15_000);
            System.out.println("[BlockchainClient] Contract call request sent. Request ID: " + requestId);
            return null; // For now, assume result handling is elsewhere
        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating ContractTransaction: " + e.getMessage());
            return null;
        }
    }

    private void executeContractFunction(String contractAddress, String funcSelector, List<String> args) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            String encodedArgs = encodeArguments(funcSelector, args);
            ContractTransaction transaction = ContractTransaction.create(
                selfAddress, contractAddress, 0L, gasLimit, gasPrice, encodedArgs, nonce, keyPair
            );

            // Serialize and send the transaction using DepChainClient
            String encodedTransaction = ClientRequest.encodeTransaction(transaction);
            String requestId = depChainClient.append(encodedTransaction, 15_000);
            System.out.println("[BlockchainClient] Contract execution request sent. Request ID: " + requestId);
        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating ContractTransaction: " + e.getMessage());
        }
    }

    private String encodeArguments(String funcSelector, List<String> args) {
        StringBuilder encoded = new StringBuilder(funcSelector);
        for (String arg : args) {
            encoded.append(arg);
        }
        return encoded.toString();
    }

    private String padHexStringTo256Bit(String hexString) {
        if (hexString.startsWith("0x")) {
            hexString = hexString.substring(2);
        }
        return "0".repeat(64 - hexString.length()) + hexString;
    }

    @Override
    public void close() {
    }
}