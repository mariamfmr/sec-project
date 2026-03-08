package pt.tecnico.depchain.hotstuff;

import java.io.*;

import java.util.Set;

/**
 * MSG
 *  ├─ block
 *  └─ QC
 */
public class MSG implements Serializable {
    private final String type;
    private final Node node;
    public final int viewNumber;
    public final QuorumCertificate justification;
    private String partialSignature;

    public MSG(String type, Node node, QuorumCertificate qc, int curRound) {
        this.type = type;
        this.node = node;
        this.viewNumber = curRound;
        this.justification = qc;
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

    public void setPartialSignature(String partialSignature) {
        this.partialSignature = partialSignature;
    }

    public String getPartialSignature() {
        return partialSignature;
    }

    public QuorumCertificate getJustification() {
        return justification;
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
                ", nodeId='" + (node != null ? node.getId() : "null") + '\'' +
                ", viewNumber=" + viewNumber +
                ", justification=" + justification +
                ", partialSignature=" + (partialSignature != null ? partialSignature : "null") +
                '}';
    }
}