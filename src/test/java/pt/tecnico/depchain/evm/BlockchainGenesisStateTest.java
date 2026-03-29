package pt.tecnico.depchain.blockchain;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.hyperledger.besu.datatypes.Address;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pt.tecnico.depchain.membership.Config;
import pt.tecnico.depchain.membership.Membership;

class BlockchainGenesisStateTest {

    private static final long CONTRACT_READ_GAS_LIMIT = 30_000L;
    private static final long CONTRACT_WRITE_GAS_LIMIT = 80_000L;
    private static final long GAS_PRICE = 1L;

    @BeforeAll
    static void setupMembership() throws Exception {
        Membership.loadCsvFile(Config.getMembershipCsv(), false);
        Membership.loadCsvFile(Config.getClientsCsv(), true);
        Membership.loadKeyStore(Config.getKeysTruststorePath(), Config.getKeyTruststorePassword());
        Membership.loadKeyStore(Config.getKeysClientTruststorePath(), Config.getKeyTruststorePassword());
        for (String id : new String[] {"replica1", "replica2", "replica3", "replica4"}) {
            Membership.buildDHMacKeys(id, Membership.getPrivateKey(id));
        }
        Membership.loadThresholdGroupKey(Config.getKeysPath() + "/threshold_group.key");
        for (String id : new String[] {"replica1", "replica2", "replica3", "replica4"}) {
            Membership.loadThresholdKeyShare(id, Config.getKeysPath() + "/threshold_share_" + id + ".key");
        }
    }

    @BeforeEach
    void resetPersistedState() throws IOException {
        Files.deleteIfExists(Config.getStatePath());
        Path blockchainPath = Config.getBlockchainPath();
        if (Files.exists(blockchainPath)) {
            try (var files = Files.walk(blockchainPath)) {
                files.sorted((a, b) -> b.compareTo(a)) // Reverse order to delete files before directories
                    .forEach(path -> {
                        try {
                            Files.delete(path);
                        } catch (IOException e) {
                            throw new RuntimeException("Failed to delete file: " + path, e);
                        }
                    });
            }
        }
    }

    @Test
    void genesisJson_loadsStateAndContractDeploymentTx() throws Exception {
        GenesisBlock genesis = GenesisBlock.loadFromJson(Config.getGenesisPath());
        String client1Address = Membership.getAddress("client1");

        assertNotNull(genesis);
        assertEquals(1, genesis.getTransactions().size(), "Expected one genesis transaction");
        assertTrue(
            genesis.getTransactions().get(0).getInput() != null && !genesis.getTransactions().get(0).getInput().isEmpty(),
            "Genesis deployment transaction should carry contract bytecode in input"
        );
        assertTrue(genesis.getState().containsKey(client1Address));
        assertTrue(
            genesis.getState().get(client1Address).getBalance().compareTo(BigInteger.ZERO) > 0,
            "Client1 genesis balance should be positive"
        );
    }

    @Test
    void blockchainInitializesFromGenesisAndAppliesGenesisTransactions() {
        Blockchain blockchain = new Blockchain("replica1");
        String client1Address = Membership.getAddress("client1");

        assertFalse(blockchain.getChain().isEmpty(), "Genesis block should be present in chain");
        assertEquals(1L, blockchain.getAccountNonce(client1Address));
    }

    @Test
    void blockchainInitializesAndStoresIstCoinDeploymentAddress() {
        Blockchain blockchain = new Blockchain("replica1");

        String deployedAddress = blockchain.getDeployedContractAddress("ISTCoin");
        assertNotNull(deployedAddress, "Expected ISTCoin deployment address to be available after genesis init");

        String canonicalClient1Address = Membership.getAddress("client1");
        Address expected = Address.contractAddress(Address.fromHexString(canonicalClient1Address), 0L);
        assertEquals(expected.toHexString(), deployedAddress,
                "ISTCoin deployment address should match canonical sender address and nonce=0 derivation");
    }

    @Test
    void applyCommittedBlock_contractCallAfterGenesis_succeedsAndIncrementsSenderNonce() {
        Blockchain blockchain = new Blockchain("replica1");
        String client1Address = Membership.getAddress("client1");

        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");
        assertNotNull(contractAddress, "Contract address should be available for post-genesis call");

        Transaction callTx = Transaction.fromGenesis(
            client1Address, contractAddress, 0L, 21_000L, 1L, 1L, "06fdde03"
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-contract-call", prev.getHash(), java.util.List.of(callTx), Membership.getAddress("replica1"));

        assertDoesNotThrow(() -> blockchain.applyCommittedBlock(committed),
                "Contract call block should execute successfully after genesis deployment");
        assertEquals(2L, blockchain.getAccountNonce(client1Address),
                "Sender nonce should increment after successful contract call transaction");
    }

    @Test
    void unknownSenderNotInGenesis_isRejectedByStateValidation() {
        Blockchain blockchain = new Blockchain("replica1");

        Transaction tx = Transaction.fromGenesis(
            "client1", Membership.getAddress("client2"), 1000L, 21_000L, 1L, 0L, ""
        );

        assertFalse(blockchain.isTransactionValidByState(tx, false));
    }

    @Test
    void stateValidation_rejectsWhenMaxGasExposureExceedsBalance() {
        Blockchain blockchain = new Blockchain("replica1");
        String client1Address = Membership.getAddress("client1");
        String address2 = Membership.getAddress("replica2"); // replica 2 starts with 1000 balance on genesis

        Transaction tx = Transaction.fromGenesis(
            address2, client1Address, 100L, 21_000L, 1L, 0L, ""
        );

        assertFalse(blockchain.isTransactionValidByState(tx, false),
            "Validation should reject tx when value + max possible fee exceeds sender balance");
    }

    @Test
    void contractCall_chargesMeasuredGasWithinExpectedBounds() {
        Blockchain blockchain = new Blockchain("replica1");
        String client1Address = Membership.getAddress("client1");

        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");
        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger before = blockchain.getDepCoinBalance(client1Address);

        long gasLimit = 90_000L;
        long gasPrice = 1L;
        Transaction tx = Transaction.fromGenesis(
            client1Address, contractAddress, 0L, gasLimit, gasPrice, 1L, "06fdde03"
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-gas-check", prev.getHash(), java.util.List.of(tx), Membership.getAddress("replica1"));
        assertDoesNotThrow(() -> blockchain.applyCommittedBlock(committed));

        BigInteger after = blockchain.getDepCoinBalance(client1Address);
        long chargedFee = before.subtract(after).longValueExact();

        assertTrue(chargedFee > 0L, "Successful contract call should charge non-zero gas fee");
        assertTrue(chargedFee < gasLimit * gasPrice,
            "Successful call should use measured gas below full gas limit exposure");
    }

    @Test
    void applyCommittedBlock_transferToUnknownRecipient_throws() {
        Blockchain blockchain = new Blockchain("replica1");
        String client1Address = Membership.getAddress("client1");

        Transaction tx = Transaction.fromGenesis(
            client1Address, "0xNEW", 1000L, 21_000L, 1L, 1L, ""
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-hash", prev.getHash(), java.util.List.of(tx), Membership.getAddress("replica1"));

        assertThrows(IllegalStateException.class, () -> blockchain.applyCommittedBlock(committed));
    }

    @Test
    void istCoin_transfer_movesTokensToRecipient() {
        Blockchain blockchain = new Blockchain("replica1");
        String owner = Membership.getAddress("client1");
        String reader = Membership.getAddress("client2");
        String recipient = Membership.getAddress("client2");
        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");

        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger amount = BigInteger.valueOf(2_500L);
        BigInteger recipientBefore = callUint256(blockchain, reader, contractAddress,
            "70a08231" + padAddress(recipient));

        TxResult transfer = executeContractCall(blockchain, owner, contractAddress,
            "a9059cbb" + padAddress(recipient) + padUint256(amount), CONTRACT_WRITE_GAS_LIMIT);

        assertTrue(transfer.getExecuted(), "transfer should execute");
        assertEquals(Transaction.RETURN, transfer.getOpcode(), "transfer should return successfully");
        assertTrue(decodeAbiBool(transfer.getReturnData()), "transfer should return true");

        BigInteger recipientAfter = callUint256(blockchain, reader, contractAddress,
            "70a08231" + padAddress(recipient));
        assertEquals(recipientBefore.add(amount), recipientAfter,
            "Recipient token balance should increase by transferred amount");
    }

    @Test
    void istCoin_approveAndTransferFrom_updatesAllowanceAndBalances() {
        Blockchain blockchain = new Blockchain("replica1");
        String owner = Membership.getAddress("client1");
        String spender = "0x4e2026d16782f1f323d0fad607def269b9d8ef31";
        String reader = spender;
        String recipient = Membership.getAddress("replica1");
        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");

        assertNotNull(owner, "Owner address should resolve from membership");
        assertNotNull(recipient, "Recipient address should resolve from membership");
        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger approved = BigInteger.valueOf(4_000L);
        BigInteger spent = BigInteger.valueOf(1_250L);

        TxResult approve = executeContractCall(blockchain, owner, contractAddress,
            "095ea7b3" + padAddress(spender) + padUint256(approved), CONTRACT_WRITE_GAS_LIMIT);
        assertTrue(approve.getExecuted(), "approve should execute");
        assertEquals(Transaction.RETURN, approve.getOpcode(), "approve should return successfully");
        assertTrue(decodeAbiBool(approve.getReturnData()), "approve should return true");

        BigInteger allowanceAfterApprove = callUint256(blockchain, reader, contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender));
        assertEquals(approved, allowanceAfterApprove, "Allowance should match approved amount");

        BigInteger recipientBefore = callUint256(blockchain, reader, contractAddress,
            "70a08231" + padAddress(recipient));

        TxResult transferFrom = executeContractCall(blockchain, spender, contractAddress,
            "23b872dd" + padAddress(owner) + padAddress(recipient) + padUint256(spent), CONTRACT_WRITE_GAS_LIMIT);
        assertTrue(transferFrom.getExecuted(), "transferFrom should execute");
        assertEquals(Transaction.RETURN, transferFrom.getOpcode(), "transferFrom should return successfully");
        assertTrue(decodeAbiBool(transferFrom.getReturnData()), "transferFrom should return true");

        BigInteger recipientAfter = callUint256(blockchain, reader, contractAddress,
            "70a08231" + padAddress(recipient));
        assertEquals(recipientBefore.add(spent), recipientAfter,
            "Recipient token balance should increase by transferFrom amount");

        BigInteger remainingAllowance = callUint256(blockchain, reader, contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender));
        assertEquals(approved.subtract(spent), remainingAllowance,
            "Remaining allowance should decrease by spent amount");
    }

    @Test
    void istCoin_approveRequiresZeroResetToPreventFrontrunning() {
        Blockchain blockchain = new Blockchain("replica1");
        String owner = Membership.getAddress("client1");
        String spender = "0x4e2026d16782f1f323d0fad607def269b9d8ef31";
        String reader = spender;
        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");

        assertNotNull(owner, "Owner address should resolve from membership");
        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger initialAllowance = BigInteger.valueOf(1_000L);
        BigInteger changedWithoutReset = BigInteger.valueOf(2_000L);
        BigInteger changedAfterReset = BigInteger.valueOf(3_000L);

        TxResult firstApprove = executeContractCall(
            blockchain,
            owner,
            contractAddress,
            "095ea7b3" + padAddress(spender) + padUint256(initialAllowance),
            CONTRACT_WRITE_GAS_LIMIT
        );
        assertEquals(Transaction.RETURN, firstApprove.getOpcode(), "Initial approve should succeed");
        assertTrue(decodeAbiBool(firstApprove.getReturnData()), "Initial approve should return true");

        BigInteger allowanceAfterFirstApprove = callUint256(
            blockchain,
            reader,
            contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender)
        );
        assertEquals(initialAllowance, allowanceAfterFirstApprove,
            "Allowance should match first approved value");

        TxResult failingApprove = executeContractCall(
            blockchain,
            owner,
            contractAddress,
            "095ea7b3" + padAddress(spender) + padUint256(changedWithoutReset),
            CONTRACT_WRITE_GAS_LIMIT
        );

        BigInteger allowanceAfterFailedApprove = callUint256(
            blockchain,
            reader,
            contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender)
        );
        assertEquals(initialAllowance, allowanceAfterFailedApprove,
            "Second approve changed allowance unexpectedly. opcode="
                + failingApprove.getOpcode()
                + ", returnData="
                + failingApprove.getReturnData());

        assertEquals(Transaction.REVERT, failingApprove.getOpcode(),
            "Changing non-zero allowance directly should revert");

        TxResult resetApprove = executeContractCall(
            blockchain,
            owner,
            contractAddress,
            "095ea7b3" + padAddress(spender) + padUint256(BigInteger.ZERO),
            CONTRACT_WRITE_GAS_LIMIT
        );
        assertEquals(Transaction.RETURN, resetApprove.getOpcode(), "Reset approve to zero should succeed");
        assertTrue(decodeAbiBool(resetApprove.getReturnData()), "Reset approve should return true");

        TxResult secondApprove = executeContractCall(
            blockchain,
            owner,
            contractAddress,
            "095ea7b3" + padAddress(spender) + padUint256(changedAfterReset),
            CONTRACT_WRITE_GAS_LIMIT
        );
        assertEquals(Transaction.RETURN, secondApprove.getOpcode(),
            "Approve after zero reset should succeed");
        assertTrue(decodeAbiBool(secondApprove.getReturnData()), "Approve after reset should return true");

        BigInteger allowanceAfterResetAndApprove = callUint256(
            blockchain,
            reader,
            contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender)
        );
        assertEquals(changedAfterReset, allowanceAfterResetAndApprove,
            "Allowance should update after zero reset then approve");
    }

    @Test
    void istCoin_transfer_withValue_executesAndAcceptsDepCoin() {
        Blockchain blockchain = new Blockchain("replica1");
        String owner = Membership.getAddress("client1");
        String recipient = Membership.getAddress("client2");
        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");

        assertNotNull(owner, "Owner address should resolve from membership");
        assertNotNull(recipient, "Recipient address should resolve from membership");
        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger tokenAmount = BigInteger.valueOf(321L);
        BigInteger depcoinValue = BigInteger.valueOf(777L);
        String transferInput = "a9059cbb" + padAddress(recipient) + padUint256(tokenAmount);

        BigInteger recipientTokenBefore = callUint256(
            blockchain,
            owner,
            contractAddress,
            "70a08231" + padAddress(recipient)
        );
        BigInteger contractDepCoinBefore = blockchain.getDepCoinBalance(contractAddress);

        TxResult transferWithValue = executeTransaction(
            blockchain,
            owner,
            contractAddress,
            depcoinValue.longValueExact(),
            CONTRACT_WRITE_GAS_LIMIT,
            transferInput
        );

        assertTrue(transferWithValue.getExecuted(), "ISTCoin transfer with value should execute");
        assertEquals(Transaction.RETURN, transferWithValue.getOpcode(), "ISTCoin transfer with value should return");
        assertTrue(decodeAbiBool(transferWithValue.getReturnData()), "ISTCoin transfer should return true");

        BigInteger recipientTokenAfter = callUint256(
            blockchain,
            owner,
            contractAddress,
            "70a08231" + padAddress(recipient)
        );
        assertEquals(
            recipientTokenBefore.add(tokenAmount),
            recipientTokenAfter,
            "Token transfer logic should execute in the same tx"
        );

        BigInteger contractDepCoinAfter = blockchain.getDepCoinBalance(contractAddress);
        assertEquals(
            contractDepCoinBefore.add(depcoinValue),
            contractDepCoinAfter,
            "Contract should receive DepCoin value in the same tx"
        );
    }

    @Test
    void loadState_persistsContractStorageAcrossRestart() {
        Blockchain blockchain = new Blockchain("replica1");
        String owner = Membership.getAddress("client1");
        String spender = "0x4e2026d16782f1f323d0fad607def269b9d8ef31";
        String reader = spender;
        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");

        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger approved = BigInteger.valueOf(7_777L);
        TxResult approve = executeContractCall(
            blockchain,
            owner,
            contractAddress,
            "095ea7b3" + padAddress(spender) + padUint256(approved),
            CONTRACT_WRITE_GAS_LIMIT
        );
        assertEquals(Transaction.RETURN, approve.getOpcode(), "approve should return successfully");
        assertTrue(decodeAbiBool(approve.getReturnData()), "approve should return true");

        BigInteger allowanceBeforeRestart = callUint256(
            blockchain,
            reader,
            contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender)
        );
        assertEquals(approved, allowanceBeforeRestart, "Pre-restart allowance should match approved value");

        Blockchain restarted = new Blockchain("replica1");
        BigInteger allowanceAfterRestart = callUint256(
            restarted,
            reader,
            contractAddress,
            "dd62ed3e" + padAddress(owner) + padAddress(spender)
        );

        assertEquals(
            approved,
            allowanceAfterRestart,
            "Allowance should persist across restart via loadState"
        );
    }

    private TxResult executeContractCall(
        Blockchain blockchain,
        String sender,
        String contractAddress,
        String input,
        long gasLimit
    ) {
        return executeTransaction(blockchain, sender, contractAddress, 0L, gasLimit, input);
    }

    private TxResult executeTransaction(
        Blockchain blockchain,
        String sender,
        String to,
        long value,
        long gasLimit,
        String input
    ) {
        long nonce = blockchain.getAccountNonce(sender);
        Transaction tx = Transaction.fromGenesis(
            sender,
            to,
            value,
            gasLimit,
            GAS_PRICE,
            nonce,
            input
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        long number = prev.getNumber() + 1;
        String hash = "test-block-" + number + "-" + input.substring(0, 8);
        Block committed = new Block(number, hash, prev.getHash(), java.util.List.of(tx), Membership.getAddress("replica1"));

        List<TxResult> results = blockchain.applyCommittedBlock(committed);
        assertEquals(1, results.size(), "Expected one tx result for one committed tx");
        return results.get(0);
    }

    private BigInteger callUint256(Blockchain blockchain, String sender, String contractAddress, String input) {
        TxResult result = executeContractCall(blockchain, sender, contractAddress, input, CONTRACT_READ_GAS_LIMIT);
        assertTrue(result.getExecuted(), "Contract call should execute");
        assertEquals(Transaction.RETURN, result.getOpcode(), "Contract call should return successfully");
        return decodeAbiUint256(result.getReturnData());
    }

    private static String padAddress(String address) {
        String raw = address.startsWith("0x") || address.startsWith("0X") ? address.substring(2) : address;
        return String.format("%064x", new BigInteger(raw, 16));
    }

    private static String padUint256(BigInteger value) {
        return String.format("%064x", value);
    }

    private static BigInteger decodeAbiUint256(String abiHex) {
        assertNotNull(abiHex, "ABI return data should not be null");
        String hex = abiHex.startsWith("0x") || abiHex.startsWith("0X") ? abiHex.substring(2) : abiHex;
        assertTrue(hex.length() >= 64, "ABI uint256 return data must contain at least one 32-byte word");
        String word = hex.substring(hex.length() - 64);
        return new BigInteger(word, 16);
    }

    private static boolean decodeAbiBool(String abiHex) {
        return !BigInteger.ZERO.equals(decodeAbiUint256(abiHex));
    }
}
