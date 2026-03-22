package pt.tecnico.depchain.evm;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.nio.file.Path;
import org.hyperledger.besu.datatypes.Address;
import org.junit.jupiter.api.Test;

class BlockchainGenesisStateTest {

    private static final Path GENESIS_PATH = Path.of("src/main/resources/evm/genesis.json");

    @Test
    void genesisJson_loadsStateAndContractDeploymentTx() throws Exception {
        GenesisBlock genesis = GenesisBlock.loadFromJson(GENESIS_PATH);

        assertNotNull(genesis);
        assertEquals(1, genesis.getTransactions().size(), "Expected one genesis transaction");
        assertTrue(
            genesis.getTransactions().get(0) instanceof ContractTransaction,
            "Genesis deployment transaction should be parsed as ContractTransaction"
        );
        assertTrue(genesis.getState().containsKey("0xA1"));
        assertEquals(BigInteger.valueOf(100000), genesis.getState().get("0xA1").getBalance());
    }

    @Test
    void blockchainInitializesFromGenesisAndAppliesGenesisTransactions() {
        Blockchain blockchain = new Blockchain();

        assertFalse(blockchain.getChain().isEmpty(), "Genesis block should be present in chain");

        // Genesis contract deployment tx is executed at startup and increments sender nonce.
        assertEquals(1L, blockchain.getAccountNonce("0xA1"));
    }

    @Test
    void blockchainInitializesAndStoresIstCoinDeploymentAddress() {
        Blockchain blockchain = new Blockchain();

        String deployedAddress = blockchain.getDeployedContractAddress("ISTCoin");
        assertNotNull(deployedAddress, "Expected ISTCoin deployment address to be available after genesis init");

        Address expected = Address.contractAddress(Address.fromHexString("0x00000000000000000000000000000000000000a1"), 0L);
        assertEquals(expected.toHexString(), deployedAddress,
                "ISTCoin deployment address should match sender=0xA1 and nonce=0 derivation");
    }

    @Test
    void applyCommittedBlock_contractCallAfterGenesis_succeedsAndIncrementsSenderNonce() {
        Blockchain blockchain = new Blockchain();

        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");
        assertNotNull(contractAddress, "Contract address should be available for post-genesis call");

        ContractTransaction callTx = ContractTransaction.fromGenesis(
            "0xA1", contractAddress, 0L, 21_000L, 1L, "06fdde03", 1L
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-contract-call", prev.getHash(), java.util.List.of(callTx));

        assertDoesNotThrow(() -> blockchain.applyCommittedBlock(committed),
                "Contract call block should execute successfully after genesis deployment");
        assertEquals(2L, blockchain.getAccountNonce("0xA1"),
                "Sender nonce should increment after successful contract call transaction");
    }

    @Test
    void unknownSenderNotInGenesis_isRejectedByStateValidation() {
        Blockchain blockchain = new Blockchain();

        ExternalTransaction tx = ExternalTransaction.fromGenesis(
            "client1", "0xB1", 1000L, 21_000L, 1L, BigInteger.valueOf(1000L), 0L
        );

        assertFalse(blockchain.isTransactionValidByState(tx, false));
    }

    @Test
    void stateValidation_rejectsWhenMaxGasExposureExceedsBalance() {
        Blockchain blockchain = new Blockchain();

        // 0xB1 starts with 1000 DepCoin in genesis.
        ExternalTransaction tx = ExternalTransaction.fromGenesis(
            "0xB1", "0xA1", 0L, 2_000L, 1L, BigInteger.ZERO, 0L
        );

        assertFalse(blockchain.isTransactionValidByState(tx, false),
            "Validation should reject tx when value + max possible fee exceeds sender balance");
    }

    @Test
    void contractCall_chargesMeasuredGasWithinExpectedBounds() {
        Blockchain blockchain = new Blockchain();

        String contractAddress = blockchain.getDeployedContractAddress("ISTCoin");
        assertNotNull(contractAddress, "Contract should be deployed during genesis");

        BigInteger before = blockchain.getAccountBalance("0xA1");

        long gasLimit = 90_000L;
        long gasPrice = 1L;
        ContractTransaction tx = ContractTransaction.fromGenesis(
            "0xA1", contractAddress, 0L, gasLimit, gasPrice, "06fdde03", 1L
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-gas-check", prev.getHash(), java.util.List.of(tx));
        assertDoesNotThrow(() -> blockchain.applyCommittedBlock(committed));

        BigInteger after = blockchain.getAccountBalance("0xA1");
        long chargedFee = before.subtract(after).longValueExact();

        assertTrue(chargedFee > 0L, "Successful contract call should charge non-zero gas fee");
        assertTrue(chargedFee < gasLimit * gasPrice,
            "Successful call should use measured gas below full gas limit exposure");
    }

    @Test
    void applyCommittedBlock_transferToUnknownRecipient_throws() {
        Blockchain blockchain = new Blockchain();

        ExternalTransaction tx = ExternalTransaction.fromGenesis(
            "0xA1", "0xNEW", 1000L, 21_000L, 1L, BigInteger.valueOf(1000L), 1L
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-hash", prev.getHash(), java.util.List.of(tx));

        assertThrows(IllegalStateException.class, () -> blockchain.applyCommittedBlock(committed));
    }
}
