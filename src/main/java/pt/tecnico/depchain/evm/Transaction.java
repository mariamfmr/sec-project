package pt.tecnico.depchain.evm;

import java.io.Serializable;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;

public abstract class Transaction implements Serializable {
    private final String from;
    private final String to;
    private final long value;
    private long gasLimit;
    private long gasPrice;
    private final long nonce;    // prevent replay attacks
    private byte[] signature;

    public Transaction(String from, String to, long value, long gasLimit, long gasPrice, long nonce) {
        this.from = from;
        this.to = to;
        this.value = value;
        this.gasLimit = gasLimit;
        this.gasPrice = gasPrice;
        this.nonce = nonce;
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

    public abstract String getInput();

    public long calculateTransactionFee(long gasUsed) {
        return Math.min(gasPrice * gasLimit, gasPrice * gasUsed);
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
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(publicKey);
        verifier.update(getSigningBytes());
        return verifier.verify(signature);
    }

    protected byte[] getSigningBytes() {
        return (from + to + nonce).getBytes();
    }
}