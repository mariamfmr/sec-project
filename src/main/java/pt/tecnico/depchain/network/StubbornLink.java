package pt.tecnico.depchain.network;

import depchain.Message;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;

/**
 * StubbornLink — retry layer.
 *
 * Wraps {@link FairLossLink} and adds a retransmission loop so that a message
 * is repeatedly sent until an ACK with the expected sequence number arrives.
 * Authentication is NOT done here; ACKs are treated as opaque {@link Message}
 * objects and passed back to the caller for verification.
 *
 * Properties:
 *  - Stubborn delivery: if a correct process sends a message infinitely often,
 *    every correct recipient eventually delivers it.
 */
public final class StubbornLink {

    /** Maximum number of send attempts before giving up. */
    static final int MAX_RETRIES = 15;

    private final FairLossLink fll;

    public StubbornLink(FairLossLink fll) {
        this.fll = fll;
    }

    /**
     * Send {@code msg} repeatedly until an ACK message is received whose
     * {@code ackSeq} matches {@code expectedAckSeq}, or until {@code MAX_RETRIES}
     * is exhausted.
     *
     * @param sock           caller-owned socket (SO_TIMEOUT must be set to {@code timeoutMs})
     * @param host           destination host
     * @param port           destination port
     * @param msg            the message to send
     * @param expectedAckSeq the sequence number that must appear in the ACK
     * @param timeoutMs      per-attempt receive timeout in milliseconds
     * @return the raw (unverified) ACK {@link Message}, or {@code null} if all retries failed
     */
    public Message stubbornSend(DatagramSocket sock, String host, int port,
                                 Message msg, long expectedAckSeq, int timeoutMs) throws Exception {
        byte[] data = msg.toByteArray();
        sock.setSoTimeout(timeoutMs);

        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            fll.flSend(sock, host, port, data);
            try {
                DatagramPacket resp = fll.flReceive(sock);
                byte[] raw = Arrays.copyOf(resp.getData(), resp.getLength());
                Message reply = Message.parseFrom(raw);

                if (reply.getAck() && reply.getAckSeq() == expectedAckSeq) {
                    return reply; // unverified — APL layer checks auth
                }
            } catch (java.net.SocketTimeoutException ste) {
                // timeout — retry
            }
        }
        return null; // all retries exhausted
    }

    /**
     * Receive a single message from {@code sock}. Does NOT send an ACK.
     * ACK responsibility belongs to the {@link AuthenticatedPerfectLink} layer.
     *
     * @return a {@link StubbornLink.Received} holding the parsed {@link Message} and
     *         the sender's address/port so the caller can reply.
     */
    public Received stubbornReceive(DatagramSocket sock) throws Exception {
        DatagramPacket packet = fll.flReceive(sock);
        byte[] raw = Arrays.copyOf(packet.getData(), packet.getLength());
        Message msg = Message.parseFrom(raw);
        return new Received(msg, packet.getAddress(), packet.getPort());
    }

    // -------------------------------------------------------------------------
    // Helper record
    // -------------------------------------------------------------------------

    /** Pairs a received {@link Message} with the source address and port. */
    public record Received(Message msg, InetAddress srcAddr, int srcPort) {}
}
