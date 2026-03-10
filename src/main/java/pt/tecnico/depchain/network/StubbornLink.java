package pt.tecnico.depchain.network;

import depchain.Message;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;

public final class StubbornLink {
    static final int MAX_RETRIES = 15;

    private final FairLossLink fll;

    // Stores the fair-loss transport used by this retrying link layer.
    public StubbornLink(FairLossLink fll) { this.fll = fll; }

    // Repeatedly sends a message until the expected ACK is received or retries are exhausted.
    public Message stubbornSend(DatagramSocket sock, String host, int port, Message msg, long expectedAckSeq,
                                int timeoutMs) throws Exception {
        byte[] data = msg.toByteArray();
        sock.setSoTimeout(timeoutMs);

        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            fll.flSend(sock, host, port, data);
            try {
                DatagramPacket resp = fll.flReceive(sock);
                byte[] raw = Arrays.copyOf(resp.getData(), resp.getLength());
                Message reply = Message.parseFrom(raw);

                if (reply.getAck() && reply.getAckSeq() == expectedAckSeq) {
                    return reply;
                }
            } catch (java.net.SocketTimeoutException ste) {
            }
        }
        return null;
    }

    // Receives and parses one message, returning it with source address metadata.
    public Received stubbornReceive(DatagramSocket sock) throws Exception {
        DatagramPacket packet = fll.flReceive(sock);
        byte[] raw = Arrays.copyOf(packet.getData(), packet.getLength());
        Message msg = Message.parseFrom(raw);
        return new Received(msg, packet.getAddress(), packet.getPort());
    }

    public record Received(Message msg, InetAddress srcAddr, int srcPort) {}
}
