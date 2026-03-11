package pt.tecnico.depchain.evm;

public class Transaction {
    private final String from;
    private final String to;
    private final long value;
    private final long gasLimit;
    private final long gasPrice;

    public Transaction(String from, String to, long value, long gasLimit, long gasPrice) {
        this.from = from;
        this.to = to;
        this.value = value;
        this.gasLimit = gasLimit;
        this.gasPrice = gasPrice;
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

    public long calculateTransactionFee(long gasUsed) {
        return Math.min(gasPrice * gasLimit, gasPrice * gasUsed);
    }
}