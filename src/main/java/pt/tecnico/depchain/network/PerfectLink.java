package pt.tecnico.depchain.network;

import depchain.Message;
import pt.tecnico.depchain.membership.Membership;

import java.net.DatagramSocket;

/**
 * PerfectLink — exactly-once delivery layer.
 *
 * Wraps {@link StubbornLink} and adds de-duplication by checking the message
 * sequence number against the per-sender high-water mark kept in
 * {@link Membership#isReplay}. A replayed (or out-of-order old) message is
 * rejected with a {@link SecurityException} before it reaches the caller.
 *
 * Authentication is NOT performed here; it is added by
 * {@link AuthenticatedPerfectLink} above.
 *
 * Properties:
 *  - Reliable delivery: if a correct sender sends a message, it is eventually
 *    delivered (guaranteed by the StubbornLink below).
 *  - No duplication: a message is delivered at most once.
 *  - No creation: only messages that were actually sent are delivered.
 */
public final class PerfectLink {

    private final StubbornLink sl;

    public PerfectLink(StubbornLink sl) {
        this.sl = sl;
    }

    /**
     * Send {@code msg} reliably by delegating to {@link StubbornLink#stubbornSend}.
     * Returns the raw (unverified) ACK from the peer, or {@code null} if all
     * retries were exhausted.
     */
    public StubbornLink.Received pSend(DatagramSocket sock, String host, int port,
                                        Message msg, long seq, int timeoutMs) throws Exception {
        Message rawAck = sl.stubbornSend(sock, host, port, msg, seq, timeoutMs);
        if (rawAck == null) return null;
        // Wrap the raw ACK in a Received so APL can inspect srcAddr if needed
        // (for a client-initiated send the source of the ACK is the server)
        return new StubbornLink.Received(rawAck, null, -1);
    }

    /**
     * Receive a message, rejecting duplicates.
     *
     * Calls {@link StubbornLink#stubbornReceive} then checks the sequence number
     * against {@link Membership#isReplay}. Throws if the message is a replay.
     *
     * @return a {@link StubbornLink.Received} whose {@code msg} is guaranteed
     *         to be fresh (not yet delivered from this sender).
     * @throws SecurityException if the message sequence number has already been seen.
     */
    public StubbornLink.Received pDeliver(DatagramSocket sock, String receiverId) throws Exception {
        StubbornLink.Received received = sl.stubbornReceive(sock);
        Message msg = received.msg();

        if (Membership.isReplay(receiverId, msg.getSenderId(), msg.getSeq())) {
            throw new SecurityException("replay detected: sender=" + msg.getSenderId()
                    + " seq=" + msg.getSeq());
        }

        return received;
    }
}
