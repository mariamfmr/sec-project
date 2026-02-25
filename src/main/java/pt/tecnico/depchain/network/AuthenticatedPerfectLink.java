package pt.tecnico.depchain.network;

import depchain.Message;
import com.google.protobuf.ByteString;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.security.PrivateKey;
import java.security.PublicKey;

public final class AuthenticatedPerfectLink {

    private static final int BYTE_SIZE = 8192;

    // doesn't break abstraction I think, 
    // even TCP has a max retries because of resource consumption
    private static final int MAX_RETRIES = 15; 

    private AuthenticatedPerfectLink() {}

    public static byte[] payloadBytes(String senderId, long seq, String content) {
        String header = senderId + "|" + Long.toUnsignedString(seq) + "|";
        byte[] hb = header.getBytes(StandardCharsets.UTF_8);
        byte[] cb = content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[hb.length + cb.length];
        System.arraycopy(hb, 0, out, 0, hb.length);
        System.arraycopy(cb, 0, out, hb.length, cb.length);
        return out;
    }

    public static Message createDataMessage(String content, long seq, String senderId, byte[] mac, byte[] sig) {
        return Message.newBuilder()
                .setMsg(content == null ? "" : content)
                .setSeq(seq)
                .setSenderId(senderId)
                .setMac(ByteString.copyFrom(mac))
                .setSignature(ByteString.copyFrom(sig))
                .setAck(false)
                .setAckSeq(0)
                .build();
    }

    public static Message createAckMessage(String senderId, long ackSeq, byte[] mac, byte[] sig) {
        return Message.newBuilder()
                .setMsg("")
                .setSeq(0)
                .setSenderId(senderId)
                .setMac(ByteString.copyFrom(mac))
                .setSignature(ByteString.copyFrom(sig))
                .setAck(true)
                .setAckSeq(ackSeq)
                .build();
    }

    public static Message buildAuthenticatedMessage(String content, long seq, String senderId, PrivateKey sk, byte[] macKey) throws Exception {
        byte[] payload = payloadBytes(senderId, seq, content);
        byte[] mac = CryptoUtils.hmac(payload, macKey);
        byte[] sig = CryptoUtils.sign(payload, sk);

        return createDataMessage(content, seq, senderId, mac, sig);
    }

    public static boolean sendWithAck(String host, int port, String content, String senderId, PrivateKey sk, byte[] macKey, int timeoutMs) throws Exception {
        long seq = SequenceManager.next(senderId); // TODO: per-sender sequence numbers for replay protection
        Message msg = buildAuthenticatedMessage(content, seq, senderId, sk, macKey);
        byte[] out = msg.toByteArray();

        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setSoTimeout(timeoutMs);
            DatagramPacket packet = new DatagramPacket(out, out.length, InetAddress.getByName(host), port);

            for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
                sock.send(packet);
                try {
                    byte[] buf = new byte[BYTE_SIZE];
                    DatagramPacket resp = new DatagramPacket(buf, buf.length);
                    sock.receive(resp);
                    byte[] data = Arrays.copyOf(resp.getData(), resp.getLength());
                    Message rmsg = Message.parseFrom(data);

                    if (!rmsg.getAck()) continue;
                    if (rmsg.getAckSeq() != seq) continue;

                    String ackSender = rmsg.getSenderId();
                    PublicKey pk = Membership.getPublicKey(ackSender);
                    byte[] macKeyRemote = Membership.getMacKey(ackSender);
                    if (pk == null || macKeyRemote == null) continue;

                    byte[] payload = payloadBytes(ackSender, rmsg.getAckSeq(), "");
                    boolean macOk = Arrays.equals(CryptoUtils.hmac(payload, macKeyRemote), rmsg.getMac().toByteArray());
                    boolean sigOk = CryptoUtils.verify(payload, rmsg.getSignature().toByteArray(), pk);

                    if (macOk && sigOk) return true;
                } catch (java.net.SocketTimeoutException ste) {
                    // retry
                }
            }
        }
        return false;
    }

    public static Message receiveAndAck(int listenPort, String myId, PrivateKey mySk, byte[] myMacKey) throws Exception {
        byte[] buf = new byte[BYTE_SIZE];
        try (DatagramSocket sock = new DatagramSocket(listenPort)) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            sock.receive(packet);
            byte[] data = Arrays.copyOf(packet.getData(), packet.getLength());
            Message msg = Message.parseFrom(data);

            String senderId = msg.getSenderId();
            PublicKey pk = Membership.getPublicKey(senderId);
            byte[] macKey = Membership.getMacKey(senderId);
            if (pk == null || macKey == null) throw new SecurityException("unknown sender");

            byte[] payload = payloadBytes(senderId, msg.getSeq(), msg.getMsg());
            boolean macOk = Arrays.equals(CryptoUtils.hmac(payload, macKey), msg.getMac().toByteArray());
            boolean sigOk = CryptoUtils.verify(payload, msg.getSignature().toByteArray(), pk);
            if (!macOk || !sigOk) throw new SecurityException("auth failed");

            if (Membership.isReplay(senderId, msg.getSeq())) throw new SecurityException("replay detected");

            long ackSeq = msg.getSeq();
            byte[] ackPayload = payloadBytes(myId, ackSeq, "");
            byte[] ackMac = CryptoUtils.hmac(ackPayload, myMacKey);
            byte[] ackSig = CryptoUtils.sign(ackPayload, mySk);

            Message ack = createAckMessage(myId, ackSeq, ackMac, ackSig);

            byte[] ackBytes = ack.toByteArray();
            DatagramPacket ackPacket = new DatagramPacket(ackBytes, ackBytes.length, packet.getAddress(), packet.getPort());
            sock.send(ackPacket);

            return msg;
        }
    }
}