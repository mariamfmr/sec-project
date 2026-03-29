package pt.tecnico.depchain.blockchain;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;

import pt.tecnico.depchain.crypto.CryptoUtils;

/**
 * Represents a blockchain transaction.
 * Transactions can be signed and verified for authenticity and integrity.
 */
public class Transaction implements Serializable {
    private final String from;
    private final String to;
    private final long value;
    private final String input;
    private long gasLimit;
    private long gasPrice;
    private final long nonce;   
    private final boolean genesisTransaction;
    private byte[] signature;

    public static String RETURN = "RETURN";
    public static String REVERT = "REVERT"; 

    protected Transaction(String from,
                          String to,
                          long value,
                          long gasLimit,
                          long gasPrice,
                          long nonce,
                          String input,
                          boolean genesisTransaction) {
        this.from = from;
        this.to = to;
        this.value = value;
        this.input = input == null ? "" : input;
        this.gasLimit = gasLimit;
        this.gasPrice = gasPrice;
        this.nonce = nonce;
        this.genesisTransaction = genesisTransaction;
    }

    // Creates a new transaction with the specified parameters and signs it using the provided key pair.
    public static Transaction create(String from,
                                     String to,
                                     long value,
                                     long gasLimit,
                                     long gasPrice,
                                     long nonce,
                                     String input,
                                     KeyPair keyPair) throws Exception {
        Transaction transaction = new Transaction(from, to, value, gasLimit, gasPrice, nonce, input, false);
        transaction.sign(keyPair.getPrivate());
        return transaction;
    }

    // Creates a transaction specifically for the genesis block with the given parameters.
    public static Transaction fromGenesis(String from,
                                          String to,
                                          long value,
                                          long gasLimit,
                                          long gasPrice,
                                          long nonce,
                                          String input) {
        return new Transaction(from, to, value, gasLimit, gasPrice, nonce, input, true);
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

    public boolean isGenesisTransaction() {
        return genesisTransaction;
    }

    public String getInput() {
        return input;
    }

    public long maxFee() {
        return gasPrice * gasLimit;
    }

    public long actualFee(long gasUsed) {
        return gasPrice * gasUsed;
    }

    public long calculateTransactionFee(long gasUsed) {
        return Math.min(maxFee(), actualFee(gasUsed));
    }

    public byte[] getSignature() {
        return signature;
    }

    public void sign(PrivateKey privateKey) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(privateKey);
        signer.update(getSigningBytes());
        this.signature = signer.sign();
    }

    public boolean verifySignature(PublicKey publicKey) throws Exception {
        if (publicKey == null || signature == null) {
            return false;
        }
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(publicKey);
        verifier.update(getSigningBytes());
        return verifier.verify(signature);
    }

    protected byte[] getSigningBytes() {
        String normalizedInput = CryptoUtils.normalizeHex(getInput());
        String data = String.join("|",
            from == null ? "" : from,
            to == null ? "" : to,
            String.valueOf(value),
            String.valueOf(gasLimit),
            String.valueOf(gasPrice),
            String.valueOf(nonce),
            normalizedInput
        );
        return data.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "Tx[from=" + from +
            ", to=" + to +
            ", value=" + value +
            ", nonce=" + nonce +
            ", genesis=" + genesisTransaction + "]";
    }
}