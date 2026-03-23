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
    private final long gasPrice = 1;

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

    private long getUserGasPrice() {
        Scanner scanner = new Scanner(System.in);
        System.out.print("Enter gas price for the transaction: ");
        while (true) {
            String input = scanner.nextLine();
            if (input.isEmpty()) {
                return gasPrice; // Use default gas price
            }
            try {
                long userGasPrice = Long.parseLong(input);
                if (userGasPrice > 0) {
                    return userGasPrice;
                } else {
                    System.out.print("Gas price must be greater than 0. Try again: ");
                }
            } catch (NumberFormatException e) {
                System.out.print("Invalid input. Enter a valid gas price: ");
            }
        }
    }

    // ------------------------------- EXTERNAL TRANSACTIONS -------------------------------
    public void executeExternal(String receiver, long amount) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            long gasPrice = getUserGasPrice();
            ExternalTransaction transaction = ExternalTransaction.create(
                selfAddress, receiver, amount, gasLimit, gasPrice, nonce, keyPair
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
        return decodeAbiString(callContractFunction(contractAddress, "06fdde03", List.of()));
    }

    public String symbol(String contractAddress) {
        return decodeAbiString(callContractFunction(contractAddress, "95d89b41", List.of()));
    }

    public BigInteger decimals(String contractAddress) {
        return decodeAbiUint256(callContractFunction(contractAddress, "313ce567", List.of()));
    }

    public BigInteger totalSupply(String contractAddress) {
        return decodeAbiUint256(callContractFunction(contractAddress, "18160ddd", List.of()));
    }

    public BigInteger balanceOf(String contractAddress, String owner) {
        String paddedOwner = padHexStringTo256Bit(owner);
        return decodeAbiUint256(callContractFunction(contractAddress, "70a08231", List.of(paddedOwner)));
    }

    public void transfer(String contractAddress, String receiver, long amount) {
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));
        long gasLimit = getUserGasLimit();
        long gasPrice = getUserGasPrice();
        executeContractFunction(contractAddress, "a9059cbb", List.of(paddedReceiver, paddedAmount));
    }

    public void transferFrom(String contractAddress, String sender, String receiver, long amount) {
        String paddedSender = padHexStringTo256Bit(sender);
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));
        executeContractFunction(contractAddress, "23b872dd", List.of(paddedSender, paddedReceiver, paddedAmount));
    }

    public void approve(String contractAddress, String spender, long amount) {
        String paddedSpender = padHexStringTo256Bit(spender);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));
        executeContractFunction(contractAddress, "095ea7b3", List.of(paddedSpender, paddedAmount));
    }

    public BigInteger allowance(String contractAddress, String owner, String spender) {
        String paddedOwner = padHexStringTo256Bit(owner);
        String paddedSpender = padHexStringTo256Bit(spender);
        return decodeAbiUint256(callContractFunction(contractAddress, "dd62ed3e", List.of(paddedOwner, paddedSpender)));
    }

    // ------------------------------- CONTRACT FUNCTION HELPERS -------------------------------
    private String callContractFunction(String contractAddress, String funcSelector, List<String> args) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            long gasPrice = getUserGasPrice();
            String encodedArgs = encodeArguments(funcSelector, args);
            ContractTransaction transaction = ContractTransaction.create(
                selfAddress, contractAddress, 0L, gasLimit, gasPrice, encodedArgs, nonce, keyPair
            );

            // Serialize and send the transaction using DepChainClient
            String encodedTransaction = ClientRequest.encodeTransaction(transaction);
            String requestId = depChainClient.append(encodedTransaction, 15_000);
            System.out.println("[BlockchainClient] Contract call request sent. Request ID: " + requestId);
            ClientReply reply = depChainClient.awaitReply(requestId, 15_000);
            if (!reply.isExecuted() || !Transaction.RETURN.equals(reply.getOpcode())) {
                return null;
            }
            return reply.getReturnData();
        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating ContractTransaction: " + e.getMessage());
            return null;
        }
    }

    private void executeContractFunction(String contractAddress, String funcSelector, List<String> args) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            long gasPrice = getUserGasPrice();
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

    private BigInteger decodeAbiUint256(String abiReturnHex) {
        if (abiReturnHex == null || abiReturnHex.isEmpty()) {
            return null;
        }

        String hex = stripHexPrefix(abiReturnHex);
        if (hex.isEmpty()) {
            return null;
        }

        if (hex.length() < 64) {
            return new BigInteger(hex, 16);
        }

        String word = hex.substring(hex.length() - 64);
        return new BigInteger(word, 16);
    }

    private String decodeAbiString(String abiReturnHex) {
        if (abiReturnHex == null || abiReturnHex.isEmpty()) {
            return null;
        }

        String hex = stripHexPrefix(abiReturnHex);
        if (hex.length() < 128) {
            return null;
        }

        try {
            int lengthIndex = 64;
            int length = new BigInteger(hex.substring(lengthIndex, lengthIndex + 64), 16).intValueExact();
            int dataStart = 128;
            int dataEnd = dataStart + (length * 2);
            if (dataEnd > hex.length()) {
                return null;
            }

            byte[] bytes = new byte[length];
            for (int i = 0; i < length; i++) {
                int idx = dataStart + (i * 2);
                bytes[i] = (byte) Integer.parseInt(hex.substring(idx, idx + 2), 16);
            }
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private String stripHexPrefix(String hex) {
        if (hex == null) {
            return "";
        }
        return (hex.startsWith("0x") || hex.startsWith("0X")) ? hex.substring(2) : hex;
    }

    @Override
    public void close() {
    }
}