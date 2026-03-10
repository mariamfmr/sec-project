package pt.tecnico.depchain.network;

import depchain.Message;

import java.net.DatagramSocket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PerfectLink — reliable, exactly-once delivery layer.
 *
 * Wraps {@link StubbornLink} and deduplicates messages by tracking every
 * (senderId, seq) pair that has already been delivered. Messages with the same
 * (senderId, seq) are silently dropped regardless of arrival order, so
 * out-of-order messages from different sequence numbers are still accepted.
 *
 * Authentication is NOT performed here; it is added by
 * {@link AuthenticatedPerfectLink} above.
 *
 * Properties:
 *  - Reliable delivery: if a correct sender sends a message, it is eventually
 *    delivered (guaranteed by the StubbornLink below).
 *  - No duplication: a (senderId, seq) pair is delivered at most once.
 *  - No creation: only messages that were actually sent are delivered.
 */
public final class PerfectLink {

    private final StubbornLink sl;
    /** Tracks delivered (senderId|seq) pairs to suppress exact duplicates. */
    private final Set<String> seen = ConcurrentHashMap.newKeySet();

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
     * Receive a message, suppressing exact duplicates.
     *
     * Calls {@link StubbornLink#stubbornReceive} then checks the (senderId, seq)
     * pair against the set of already-delivered messages. If the pair has been
     * seen before, a {@link SecurityException} is thrown; otherwise the pair is
     * recorded and the message is returned. Out-of-order messages with distinct
     * sequence numbers are always accepted.
     *
     * @return a {@link StubbornLink.Received} guaranteed to be a fresh (senderId, seq) pair.
     * @throws SecurityException if this exact (senderId, seq) has already been delivered.
     */
    public StubbornLink.Received pDeliver(DatagramSocket sock, String receiverId) throws Exception {
        StubbornLink.Received received = sl.stubbornReceive(sock);
        Message msg = received.msg();
        String key = msg.getSenderId() + "|" + msg.getSeq();
        if (!seen.add(key)) {
            throw new SecurityException("duplicate message: sender=" + msg.getSenderId()
                    + " seq=" + msg.getSeq());
        }
        return received;
    }
}
