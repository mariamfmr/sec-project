package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.CryptoUtils;

import java.io.*;

/**
 * MSG
 *  ├─ block
 *  └─ QC
 */
public class MSG implements Serializable {
    private final String type;
    private final Node node;
    private final int viewNumber;
    private final QuorumCertificate justification;
    private byte[] partialSignature;
    private final String from; // sender id

    public MSG(String type, Node node, QuorumCertificate qc, int viewNumber, String from) {
        this.type = type;
        this.node = node;
        this.viewNumber = viewNumber;
        this.justification = qc;
        this.from = from;
    }

    public String getType() {
        return type;
    }

    public Node getNode() {
        return node;
    }

    public int getViewNumber() {
        return viewNumber;
    }

    public String getFrom() {
        return from;
    }

    public void setPartialSignature(byte[] partialSignature) {
        this.partialSignature = partialSignature;
    }

    public byte[] getPartialSignature() {
        return partialSignature;
    }

    public QuorumCertificate getJustification() {
        return justification;
    }

    /**
     * Canonical bytes representing a vote for (type, node, viewNumber) — excludes sender id.
     * All replicas produce identical bytes for the same vote target, enabling threshold signing.
     */
    public static byte[] voteContentBytes(String type, Node node, int viewNumber) {
        String content = type + "|" + viewNumber + "|" + (node != null ? node.getId() : "null");
        return content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    public static byte[] serialize(MSG msg) throws IOException {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
             ObjectOutputStream oos = new ObjectOutputStream(bos)) {
            oos.writeObject(msg);
            return bos.toByteArray();
        }
    }

    public static MSG deserialize(byte[] data) throws IOException, ClassNotFoundException {
        try (ByteArrayInputStream bis = new ByteArrayInputStream(data);
             ObjectInputStream ois = new ObjectInputStream(bis)) {
            return (MSG) ois.readObject();
        }
    }

    @Override
    public String toString() {
        return "MSG{" +
                "type='" + type + '\'' +
                ", from='" + from + '\'' +
                ", nodeId='" + (node != null ? node.getId() : "null") + '\'' +
                ", viewNumber=" + viewNumber +
                ", justification=" + justification +
                ", partialSignature=" + (partialSignature != null ? CryptoUtils.bytesToHex(partialSignature).substring(0, 10) + "..." : "null") +
                '}';
    }
}