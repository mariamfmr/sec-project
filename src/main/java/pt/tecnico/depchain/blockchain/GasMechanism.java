package pt.tecnico.depchain.blockchain;

import org.web3j.protocol.core.methods.response.TransactionReceipt;

/**
 * Provides mechanisms for calculating gas costs.
 */
public class GasMechanism {
    private static final long BASE_GAS = 21000;   // Base gas cost for a transaction
    private static final long GAS_PER_BYTE = 16;  // Gas cost per byte of data

    public static long calculateGasCost(String data) {
        String safeData = data == null ? "" : data;
        return BASE_GAS + (safeData.length() * GAS_PER_BYTE);
    }
}