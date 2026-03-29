package pt.tecnico.depchain.blockchain;

import java.io.Serializable;
import java.security.PrivateKey;
import java.security.PublicKey;

import pt.tecnico.depchain.crypto.CryptoUtils;

/**
 * Represents the result of a transaction execution.
 */
public class TxResult implements Serializable {

    private final Transaction transaction;
    private final long gasUsed;
    private final boolean executed;
    private final String returnData;
    private final String opcode;
    private final byte[] signature;

    public TxResult(Transaction transaction, long gasUsed, boolean executed, String returnData, String opcode, PrivateKey privKey) {
        this.transaction = transaction;
        this.gasUsed = gasUsed;
        this.executed = executed;
        this.returnData = returnData;
        this.opcode = opcode;
        this.signature = privKey == null ? null : sign(privKey);
    }

    public TxResult(Transaction transaction, long gasUsed, boolean executed, String returnData, String opcode, byte[] signature) {
        this.transaction = transaction;
        this.gasUsed = gasUsed;
        this.executed = executed;
        this.returnData = returnData;
        this.opcode = opcode;
        this.signature = signature;
    }

    private byte[] sign(PrivateKey privKey) {
        try {
            // Serialize the fields to create the data to be signed
            byte[] data = CryptoUtils.serializeObject(new Object[]{transaction, executed, returnData, opcode});
            return CryptoUtils.sign(data, privKey);
        } catch (Exception e) {
            throw new RuntimeException("Failed to sign transaction result", e);
        }
    }

    public boolean verifySignature(PublicKey pubKey) {
        try {
            if (pubKey == null || signature == null) {
                return false;
            }
            // Serialize the fields to create the data to be verified
            byte[] data = CryptoUtils.serializeObject(new Object[]{transaction, executed, returnData, opcode});
            return CryptoUtils.verify(data, signature, pubKey);
        } catch (Exception e) {
            return false;
        }
    }

    public Transaction getTransaction() {
        return transaction;
    }

    public long getGasUsed() {
        return gasUsed;
    }

    public boolean getExecuted() {
        return executed;
    }

    public String getReturnData() {
        return returnData;
    }

    public String getOpcode() {
        return opcode;
    }

    public byte[] getSignature() {
        return signature;
    }
}