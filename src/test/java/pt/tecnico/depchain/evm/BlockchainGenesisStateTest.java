package pt.tecnico.depchain.evm;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import org.hyperledger.besu.datatypes.Address;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pt.tecnico.depchain.membership.Config;
import pt.tecnico.depchain.membership.Membership;

class BlockchainGenesisStateTest {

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

    @Test
    void genesisJson_loadsStateAndContractDeploymentTx() throws Exception {
        GenesisBlock genesis = GenesisBlock.loadFromJson(Config.getGenesisPath());
        String client1Address = Membership.getAddress("client1");

        assertNotNull(genesis);
        assertEquals(1, genesis.getTransactions().size(), "Expected one genesis transaction");
        assertTrue(
            genesis.getTransactions().get(0) instanceof ContractTransaction,
            "Genesis deployment transaction should be parsed as ContractTransaction"
        );
        assertTrue(genesis.getState().containsKey(client1Address));
        assertEquals(BigInteger.valueOf(100000), genesis.getState().get(client1Address).getBalance());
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

        ContractTransaction callTx = ContractTransaction.fromGenesis(
            client1Address, contractAddress, 0L, 21_000L, 1L, "06fdde03", 1L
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

        ExternalTransaction tx = ExternalTransaction.fromGenesis(
            "client1", Membership.getAddress("client2"), 1000L, 21_000L, 1L, 0L
        );

        assertFalse(blockchain.isTransactionValidByState(tx, false));
    }

    @Test
    void stateValidation_rejectsWhenMaxGasExposureExceedsBalance() {
        Blockchain blockchain = new Blockchain("replica1");
        String client1Address = Membership.getAddress("client1");
        String address2 = Membership.getAddress("replica2"); // replica 2 starts with 1000 balance on genesis

        ExternalTransaction tx = ExternalTransaction.fromGenesis(
            address2, client1Address, 100L, 21_000L, 1L, 0L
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
        ContractTransaction tx = ContractTransaction.fromGenesis(
            client1Address, contractAddress, 0L, gasLimit, gasPrice, "06fdde03", 1L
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

        ExternalTransaction tx = ExternalTransaction.fromGenesis(
            client1Address, "0xNEW", 1000L, 21_000L, 1L, 1L
        );

        Block prev = blockchain.getChain().get(blockchain.getChain().size() - 1);
        Block committed = new Block(1L, "block-1-hash", prev.getHash(), java.util.List.of(tx), Membership.getAddress("replica1"));

        assertThrows(IllegalStateException.class, () -> blockchain.applyCommittedBlock(committed));
    }
}
