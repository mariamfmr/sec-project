package pt.tecnico.depchain.evm;

public class GasMechanism {
    private static final long BASE_GAS = 21000; // Base gas cost for a transaction
    private static final long GAS_PER_BYTE = 16; // Gas cost per byte of data

    public static long calculateGasCost(String data) {
        return BASE_GAS + (data.length() * GAS_PER_BYTE);
    }
}