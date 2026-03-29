package pt.tecnico.depchain.client;

import java.io.Closeable;
import java.math.BigInteger;
import java.security.KeyPair;
import java.util.List;
import java.util.Scanner;
import pt.tecnico.depchain.blockchain.Transaction;

/**
 * BlockchainClient is the main client class that allows users to send commands to the blockchain and receive replies.
*/
public class BlockchainClient implements Closeable {

    private final String selfAddress;
    private final KeyPair keyPair;
    private final DepChainClient depChainClient;

    // Constructor
    public BlockchainClient(String selfAddress, KeyPair keyPair, DepChainClient depChainClient) {
        this.selfAddress = selfAddress;
        this.keyPair = keyPair;
        this.depChainClient = depChainClient;
    }

    private long getNextNonce(String address) throws Exception {
        // Query the current nonce for the address from the blockchain
        long nonce = depChainClient.getNonce(address);
        Thread.sleep(100);
        return nonce;
    }

    private long getUserGasLimit() {
        // Prompt the user to enter a gas limit for the transaction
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
        // Prompt the user to enter a gas price for the transaction
        Scanner scanner = new Scanner(System.in);
        System.out.print("Enter gas price for the transaction: ");
        while (true) {
            String input = scanner.nextLine();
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

    // ------------------------------- TRANSACTIONS -------------------------------

    // Creates and submits a transaction to the blockchain, optionally waiting for a reply.
    private String submitTransaction(String to, long value, String data, boolean waitReply) throws Exception {
        long nonce = getNextNonce(selfAddress);
        long gasLimit = getUserGasLimit();
        long gasPrice = getUserGasPrice();

        Transaction transaction = Transaction.create(
            selfAddress,
            to,
            value,
            gasLimit,
            gasPrice,
            nonce,
            data,
            keyPair
        );

        String encodedTransaction = ClientRequest.encodeTransaction(transaction);
        String requestId = depChainClient.append(encodedTransaction, 15_000);

        if (waitReply) {
            ClientReply reply = depChainClient.awaitReply(requestId, 15_000);
            if (!reply.isExecuted() || !Transaction.RETURN.equals(reply.getOpcode())) {
                return null;
            }
            return reply.getReturnData();
        }

        return requestId;
    }

    // Executes a transfer of DepCoin from the client's address to a receiver address with the specified amount.
    public void executeExternal(String receiver, long amount) {
        try {
            String requestId = submitTransaction(receiver, amount, "", false);

            System.out.println("[BlockchainClient] DepCoin transfer request sent. Request ID: " + requestId);
        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating transfer transaction: " + e.getMessage());
        }
    }

    // ------------------------------- ERC20 CONTRACT INTERACTIONS -------------------------------
    
    // Gets the name of the token from the contract
    public String name(String contractAddress) {
        return decodeAbiString(callContractFunction(contractAddress, "06fdde03", List.of()));
    }

    // Gets the symbol of the token from the contract
    public String symbol(String contractAddress) {
        return decodeAbiString(callContractFunction(contractAddress, "95d89b41", List.of()));
    }

    // Gets the number of decimals used by the token from the contract
    public BigInteger decimals(String contractAddress) {
        return decodeAbiUint256(callContractFunction(contractAddress, "313ce567", List.of()));
    }

    // Gets the total supply of the token from the contract
    public BigInteger totalSupply(String contractAddress) {
        return decodeAbiUint256(callContractFunction(contractAddress, "18160ddd", List.of()));
    }

    // Gets the token balance of a specific owner from the contract
    public BigInteger balanceOf(String contractAddress, String owner) {
        // Pad the owner address to 256 bits
        String paddedOwner = padHexStringTo256Bit(owner);
        return decodeAbiUint256(callContractFunction(contractAddress, "70a08231", List.of(paddedOwner)));
    }

    // Transfers tokens from the client's address to a receiver using the contract's transfer function
    public void transfer(String contractAddress, String receiver, long amount) {
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));

        executeContractFunction(contractAddress, "a9059cbb", List.of(paddedReceiver, paddedAmount));
    }

    // Transfers tokens from one address to another using the contract's transferFrom function
    public void transferFrom(String contractAddress, String sender, String receiver, long amount) {
        String paddedSender = padHexStringTo256Bit(sender);
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));

        executeContractFunction(contractAddress, "23b872dd", List.of(paddedSender, paddedReceiver, paddedAmount));
    }

    // Approves a spender to spend a certain amount of tokens on behalf of the client's address using the contract's approve function
    public void approve(String contractAddress, String spender, long amount) {
        String paddedSpender = padHexStringTo256Bit(spender);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));

        executeContractFunction(contractAddress, "095ea7b3", List.of(paddedSpender, paddedAmount));
    }

    // Gets the remaining allowance that a spender has to spend tokens on behalf of an owner using the contract's allowance function
    public BigInteger allowance(String contractAddress, String owner, String spender) {
        String paddedOwner = padHexStringTo256Bit(owner);
        String paddedSpender = padHexStringTo256Bit(spender);

        return decodeAbiUint256(callContractFunction(contractAddress, "dd62ed3e", List.of(paddedOwner, paddedSpender)));
    }

    // Executes an ISTCoin transfer while sending native DepCoin value to the contract.
    public void transferWithDepCoin(String contractAddress, String receiver, long amount, long depCoinValue) {
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));
        executeContractFunctionWithValue(contractAddress, "a9059cbb", List.of(paddedReceiver, paddedAmount), depCoinValue);
    }

    // Executes an ISTCoin transferFrom while sending native DepCoin value to the contract.
    public void transferFromWithDepCoin(String contractAddress, String sender, String receiver, long amount, long depCoinValue) {
        String paddedSender = padHexStringTo256Bit(sender);
        String paddedReceiver = padHexStringTo256Bit(receiver);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));
        executeContractFunctionWithValue(
            contractAddress,
            "23b872dd",
            List.of(paddedSender, paddedReceiver, paddedAmount),
            depCoinValue
        );
    }

    // Executes an ISTCoin approve while sending native DepCoin value to the contract.
    public void approveWithDepCoin(String contractAddress, String spender, long amount, long depCoinValue) {
        String paddedSpender = padHexStringTo256Bit(spender);
        String paddedAmount = padHexStringTo256Bit(Long.toHexString(amount));
        executeContractFunctionWithValue(contractAddress, "095ea7b3", List.of(paddedSpender, paddedAmount), depCoinValue);
    }

    // Retrieves the name of the token from the contract while transferring DepCoin.
    public String nameWithDepCoin(String contractAddress, long depCoinValue) {
        return decodeAbiString(callContractFunctionWithValue(contractAddress, "06fdde03", List.of(), depCoinValue));
    }

    // Retrieves the symbol of the token from the contract while transferring DepCoin.
    public String symbolWithDepCoin(String contractAddress, long depCoinValue) {
        return decodeAbiString(callContractFunctionWithValue(contractAddress, "95d89b41", List.of(), depCoinValue));
    }

    // Retrieves the number of decimals used by the token from the contract while transferring DepCoin.
    public BigInteger decimalsWithDepCoin(String contractAddress, long depCoinValue) {
        return decodeAbiUint256(callContractFunctionWithValue(contractAddress, "313ce567", List.of(), depCoinValue));
    }

    // Retrieves the total supply of the token from the contract while transferring DepCoin.
    public BigInteger totalSupplyWithDepCoin(String contractAddress, long depCoinValue) {
        return decodeAbiUint256(callContractFunctionWithValue(contractAddress, "18160ddd", List.of(), depCoinValue));
    }


    // Retrieves the token balance of a specific owner from the contract while transferring DepCoin.
    public BigInteger balanceOfWithDepCoin(String contractAddress, String owner, long depCoinValue) {
        String paddedOwner = padHexStringTo256Bit(owner);
        return decodeAbiUint256(callContractFunctionWithValue(contractAddress, "70a08231", List.of(paddedOwner), depCoinValue));
    }

    // Retrieves the remaining allowance for a spender on behalf of an owner from the contract while transferring DepCoin.
    public BigInteger allowanceWithDepCoin(String contractAddress, String owner, String spender, long depCoinValue) {
        String paddedOwner = padHexStringTo256Bit(owner);
        String paddedSpender = padHexStringTo256Bit(spender);
        return decodeAbiUint256(
            callContractFunctionWithValue(contractAddress, "dd62ed3e", List.of(paddedOwner, paddedSpender), depCoinValue)
        );
    }

    // ------------------------------- CONTRACT FUNCTION HELPERS -------------------------------

    // Executes a contract function call with no value transfer.
    private String callContractFunction(String contractAddress, String funcSelector, List<String> args) {
        try {
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            long gasPrice = getUserGasPrice();
            String encodedArgs = encodeArguments(funcSelector, args);

            Transaction transaction = Transaction.create(
                selfAddress,
                contractAddress,
                0L,
                gasLimit,
                gasPrice,
                nonce,
                encodedArgs,
                keyPair
            );

            String encodedTransaction = ClientRequest.encodeTransaction(transaction);
            String requestId = depChainClient.append(encodedTransaction, 15_000);

            System.out.println("[BlockchainClient] Contract call request sent. Request ID: " + requestId);
            ClientReply reply = depChainClient.awaitReply(requestId, 15_000);
            if (!reply.isExecuted() || !Transaction.RETURN.equals(reply.getOpcode())) {
                return null;
            }
            return reply.getReturnData();

        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating contract-call transaction: " + e.getMessage());
            return null;
        }
    }

    // Executes a contract function call with a DepCoin value transfer.
    private String callContractFunctionWithValue(
        String contractAddress,
        String funcSelector,
        List<String> args,
        long depCoinValue
    ) {
        try {
            if (depCoinValue < 0) {
                throw new IllegalArgumentException("DepCoin value cannot be negative");
            }
            long nonce = getNextNonce(selfAddress);
            long gasLimit = getUserGasLimit();
            long gasPrice = getUserGasPrice();
            String encodedArgs = encodeArguments(funcSelector, args);

            Transaction transaction = Transaction.create(
                selfAddress,
                contractAddress,
                depCoinValue,
                gasLimit,
                gasPrice,
                nonce,
                encodedArgs,
                keyPair
            );

            String encodedTransaction = ClientRequest.encodeTransaction(transaction);
            String requestId = depChainClient.append(encodedTransaction, 15_000);

            System.out.println("[BlockchainClient] Mixed contract call request sent. Request ID: " + requestId);
            ClientReply reply = depChainClient.awaitReply(requestId, 15_000);
            if (!reply.isExecuted() || !Transaction.RETURN.equals(reply.getOpcode())) {
                return null;
            }
            return reply.getReturnData();

        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating mixed contract-call transaction: " + e.getMessage());
            return null;
        }
    }

    // Executes a contract function call without value transfer.
    private void executeContractFunction(String contractAddress, String funcSelector, List<String> args) {
        try {
            String encodedArgs = encodeArguments(funcSelector, args);
            String requestId = submitTransaction(contractAddress, 0L, encodedArgs, false);
            System.out.println("[BlockchainClient] Contract execution request sent. Request ID: " + requestId);

        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating contract transaction: " + e.getMessage());
        }
    }

    // Executes a contract function call with a DepCoin value transfer.
    private void executeContractFunctionWithValue(
        String contractAddress,
        String funcSelector,
        List<String> args,
        long depCoinValue
    ) {
        try {
            if (depCoinValue < 0) {
                throw new IllegalArgumentException("DepCoin value cannot be negative");
            }
            String encodedArgs = encodeArguments(funcSelector, args);
            String requestId = submitTransaction(contractAddress, depCoinValue, encodedArgs, false);
            System.out.println(
                "[BlockchainClient] Mixed contract transaction sent. Request ID: "
                    + requestId
                    + " (value="
                    + depCoinValue
                    + ")"
            );

        } catch (Exception e) {
            System.err.println("[BlockchainClient] Error creating mixed contract transaction: " + e.getMessage());
        }
    }

    // ------------------------------- ABI ENCODING/DECODING HELPERS -------------------------------

    // Encodes the function selector and arguments into ABI format for contract calls.
    private String encodeArguments(String funcSelector, List<String> args) {
        StringBuilder encoded = new StringBuilder(funcSelector);
        for (String arg : args) {
            encoded.append(arg);
        }
        return encoded.toString();
    }

    // Pads a hexadecimal string to 256 bits for ABI encoding.
    private String padHexStringTo256Bit(String hexString) {
        if (hexString.startsWith("0x")) {
            hexString = hexString.substring(2);
        }
        return "0".repeat(64 - hexString.length()) + hexString;
    }

    // Decodes a 256-bit ABI-encoded unsigned integer from a hexadecimal string.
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

    // Decodes an ABI-encoded string from a hexadecimal string.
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

    // Removes the "0x" prefix from a hexadecimal string, if present.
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