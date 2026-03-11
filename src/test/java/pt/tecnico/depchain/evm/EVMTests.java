package pt.tecnico.depchain.evm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EVMTests {

    @Test
    void testCalculateTransactionFee() {
        Transaction tx = new Transaction("0xFrom", "0xTo", 100, 21000, 10);

        long gasUsed = 15000;
        long fee = tx.calculateTransactionFee(gasUsed);

        assertEquals(150000, fee); // gasPrice * gasUsed
    }

    // Test when gas used exceeds gas limit
    @Test
    void testCalculateTransactionFeeWithGasLimit() {
        Transaction tx = new Transaction("0xFrom", "0xTo", 100, 21000, 10);

        long gasUsed = 25000; // Exceeds gas limit
        long fee = tx.calculateTransactionFee(gasUsed);

        assertEquals(210000, fee); // gasPrice * gasLimit
    }

    // Tests for GenesisBlock
    @Test
    void testGenesisBlockCreation() {
        GenesisBlock genesisBlock = new GenesisBlock();

        assertEquals(0, genesisBlock.getNumber());
        assertEquals("0x0", genesisBlock.getHash());
    }

    // Tests for GasMechanism
    @Test
    void testCalculateGasCost() {
        String data = "test";
        long gasCost = GasMechanism.calculateGasCost(data);

        long expectedCost = 21000 + (data.length() * 16);
        assertEquals(expectedCost, gasCost);
    }

    // Test with empty data
    @Test
    void testCalculateGasCostWithEmptyData() {
        String data = "";
        long gasCost = GasMechanism.calculateGasCost(data);

        assertEquals(21000, gasCost);
    }
}