package pt.tecnico.depchain.network;

import depchain.Message;
import java.net.DatagramSocket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PerfectLink: reliable, exactly-once delivery layer.
 *
 * Wraps StubbornLink and deduplicates messages by tracking every
 * (senderId, seq) pair that has already been delivered. Messages with the same
 * (senderId, seq) are silently dropped regardless of arrival order, so
 * out-of-order messages from different sequence numbers are still accepted.
 *
 * Properties:
 *  - Reliable delivery: if a correct sender sends a message, it is eventually
 *    delivered.
 *  - No duplication: a (senderId, seq) pair is delivered at most once.
 *  - No creation: only messages that were actually sent are delivered.
 */
public final class PerfectLink {
    private final StubbornLink sl;
    
    // Tracks delivered (senderId|seq) pairs to suppress duplicates
    private final Set<String> seen = ConcurrentHashMap.newKeySet();

    public PerfectLink(StubbornLink sl) { this.sl = sl; }

    // Send msg reliably by delegating to StubbornLink#stubbornSend
    // Returns the raw (unverified) ACK from the peer, or null if all retries were exhausted
    public StubbornLink.Received pSend(DatagramSocket sock, String host, int port, Message msg, long seq, int timeoutMs)
        throws Exception {
        Message rawAck = sl.stubbornSend(sock, host, port, msg, seq, timeoutMs);
        if (rawAck == null) return null;
        return new StubbornLink.Received(rawAck, null, -1);
    }

    // Receive a message, suppressing exact duplicates
    public StubbornLink.Received pDeliver(DatagramSocket sock, String receiverId) throws Exception {
        StubbornLink.Received received = sl.stubbornReceive(sock);
        Message msg = received.msg();
        String key = msg.getSenderId() + "|" + msg.getSeq();
        if (!seen.add(key)) {
            throw new SecurityException("duplicate message: sender=" + msg.getSenderId() + " seq=" + msg.getSeq());
        }
        return received;
    }
}
