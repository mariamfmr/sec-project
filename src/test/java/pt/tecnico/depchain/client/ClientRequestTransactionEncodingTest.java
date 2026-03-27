package pt.tecnico.depchain.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import pt.tecnico.depchain.evm.Transaction;

class ClientRequestTransactionEncodingTest {

    @Test
    void encodeTransaction_usesUnifiedPrefixAndRoundTrips() throws Exception {
        Transaction tx = Transaction.fromGenesis(
            "0xsender",
            "0xcontract",
            42L,
            80_000L,
            2L,
            7L,
            "a9059cbb0000000000000000000000000000000000000000000000000000000000000001"
        );

        String encoded = ClientRequest.encodeTransaction(tx);
        assertTrue(encoded.startsWith("TX:"), "Encoded transaction should use unified TX prefix");

        Transaction decoded = ClientRequest.decodeTransaction(encoded);
        assertSameTransaction(tx, decoded);
    }

    @Test
    void decodeTransaction_acceptsLegacyPrefixes() throws Exception {
        Transaction tx = Transaction.fromGenesis(
            "0xfrom",
            "0xto",
            10L,
            21_000L,
            1L,
            3L,
            ""
        );

        String encoded = ClientRequest.encodeTransaction(tx);

        Transaction decodedExternal = ClientRequest.decodeTransaction(encoded.replaceFirst("^TX:", "EXTERNAL:"));
        Transaction decodedContract = ClientRequest.decodeTransaction(encoded.replaceFirst("^TX:", "CONTRACT:"));

        assertSameTransaction(tx, decodedExternal);
        assertSameTransaction(tx, decodedContract);
    }

    @Test
    void decodeTransaction_rejectsUnknownPrefix() throws Exception {
        Transaction tx = Transaction.fromGenesis(
            "0xfrom",
            "0xto",
            1L,
            21_000L,
            1L,
            0L,
            ""
        );

        String encoded = ClientRequest.encodeTransaction(tx);
        String invalid = encoded.replaceFirst("^TX:", "INVALID:");

        assertThrows(IllegalArgumentException.class, () -> ClientRequest.decodeTransaction(invalid));
    }

    private static void assertSameTransaction(Transaction expected, Transaction actual) {
        assertEquals(expected.getFrom(), actual.getFrom());
        assertEquals(expected.getTo(), actual.getTo());
        assertEquals(expected.getValue(), actual.getValue());
        assertEquals(expected.getGasLimit(), actual.getGasLimit());
        assertEquals(expected.getGasPrice(), actual.getGasPrice());
        assertEquals(expected.getNonce(), actual.getNonce());
        assertEquals(expected.getInput(), actual.getInput());
        assertEquals(expected.isGenesisTransaction(), actual.isGenesisTransaction());
    }
}
