package pt.tecnico.depchain.evm;

public class Transaction {
    private final String from;
    private final String to;
    private final long value;
    private final long gasLimit;
    private final long gasPrice;
    private final String input; // smart contract calls
    private final long nonce;    // prevent replay attacks

    public Transaction(String from, String to, long value, long gasLimit, long gasPrice, String input) {
        this(from, to, value, gasLimit, gasPrice, input, 0);
    }

    public Transaction(String from, String to, long value, long gasLimit, long gasPrice, String input, long nonce) {
        this.from = from;
        this.to = to;
        this.value = value;
        this.gasLimit = gasLimit;
        this.gasPrice = gasPrice;
        this.input = input;
        this.nonce = nonce;
    }

    public String getInput() {
        return input;
    }

    public String getFrom() {
        return from;
    }

    public String getTo() {
        return to;
    }

    public long getValue() {
        return value;
    }

    public long getGasLimit() {
        return gasLimit;
    }

    public long getGasPrice() {
        return gasPrice;
    }

    public long getNonce() {
        return nonce;
    }

    public long calculateTransactionFee(long gasUsed) {
        return Math.min(gasPrice * gasLimit, gasPrice * gasUsed);
    }
}