package pt.tecnico.depchain.network;

import depchain.Message;
import com.google.protobuf.ByteString;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.hotstuff.MSG;

import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.security.PrivateKey;
import java.security.PublicKey;

/**
 * AuthenticatedPerfectLink — top-most network layer.
 *
 * Adds HMAC + ECDSA authentication on top of {@link PerfectLink}. Only
 * messages whose MAC and signature both verify are delivered to the caller.
 * ACKs are also authenticated and verified here; lower layers treat them as
 * opaque {@link Message} objects.
 *
 * Layer stack (top → bottom):
 *   AuthenticatedPerfectLink  ← auth (HMAC + ECDSA)
 *       └─ PerfectLink        ← de-duplication (replay detection)
 *           └─ StubbornLink   ← retry loop until ACK
 *               └─ FairLossLink ← raw UDP send / receive
 *
 * Properties:
 *  - Authenticated perfect delivery: messages are delivered if and only if
 *    they were sent by the claimed sender and have not been replayed.
 */
public final class AuthenticatedPerfectLink {

    private final PerfectLink pl;
    private final FairLossLink fll;

    public AuthenticatedPerfectLink(PerfectLink pl, FairLossLink fll) {
        this.pl = pl;
        this.fll = fll;
    }

    /**
     * Convenience factory: builds the full
     * FairLossLink → StubbornLink → PerfectLink → APL chain with defaults.
     */
    public static AuthenticatedPerfectLink createDefault() {
        FairLossLink fll = new FairLossLink();
        StubbornLink sl  = new StubbornLink(fll);
        PerfectLink  pl  = new PerfectLink(sl);
        return new AuthenticatedPerfectLink(pl, fll);
    }

    // -------------------------------------------------------------------------
    // Pure (stateless) helpers — kept static; used directly by tests
    // -------------------------------------------------------------------------

    public static byte[] payloadBytes(String senderId, long seq, byte[] content) {
        String header = senderId + "|" + Long.toUnsignedString(seq) + "|";
        byte[] hb = header.getBytes(StandardCharsets.UTF_8);
        byte[] cb = content == null ? new byte[0] : content;
        byte[] out = new byte[hb.length + cb.length];
        System.arraycopy(hb, 0, out, 0, hb.length);
        System.arraycopy(cb, 0, out, hb.length, cb.length);
        return out;
    }

    public static Message createDataMessage(byte[] content, long seq, String senderId, byte[] mac, byte[] sig) {
        return Message.newBuilder()
                .setMsg(ByteString.copyFrom(content))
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
                .setMsg(ByteString.EMPTY)
                .setSeq(0)
                .setSenderId(senderId)
                .setMac(ByteString.copyFrom(mac))
                .setSignature(ByteString.copyFrom(sig))
                .setAck(true)
                .setAckSeq(ackSeq)
                .build();
    }

    public static Message buildAuthenticatedMessage(byte[] content, long seq, String senderId,
                                                     PrivateKey sk, byte[] macKey) throws Exception {
        byte[] payload = payloadBytes(senderId, seq, content);
        byte[] mac     = CryptoUtils.hmac(payload, macKey);
        byte[] sig     = CryptoUtils.sign(payload, sk);
        return createDataMessage(content, seq, senderId, mac, sig);
    }

    // -------------------------------------------------------------------------
    // Instance methods
    // -------------------------------------------------------------------------

    /**
     * Send {@code content} to {@code host:port} with authenticated retries.
     *
     * Builds an authenticated message (HMAC + ECDSA), hands it to
     * {@link PerfectLink#pSend} (which drives the {@link StubbornLink} retry
     * loop), then verifies the HMAC and signature on the returned ACK.
     *
     * @return {@code true} if an authenticated ACK was received before retries ran out
     */
    public boolean aplSend(String host, int port, byte[] content, String senderId,
                            PrivateKey sk, byte[] macKey, int timeoutMs) throws Exception {
        long seq = SequenceManager.next(senderId);

        String recipientId = Membership.getId(host, port);
        if (recipientId == null) throw new SecurityException("unknown recipient at " + host + ":" + port);
        byte[] dhMacKey = Membership.getDHMacKey(senderId, recipientId);
        if (dhMacKey == null) throw new SecurityException("no DH MAC key for " + recipientId + " — call Membership.buildDHMacKeys first");

        Message msg = buildAuthenticatedMessage(content, seq, senderId, sk, dhMacKey);

        try (DatagramSocket sock = new DatagramSocket()) {
            System.out.println("Sending message to " + host + ":" + port + " with seq " + seq);
            StubbornLink.Received ackReceived = pl.pSend(sock, host, port, msg, seq, timeoutMs);
            if (ackReceived == null) return false;

            Message rmsg      = ackReceived.msg();
            String ackSender  = rmsg.getSenderId();
            PublicKey pk      = Membership.getPublicKey(ackSender);
            byte[] remoteKey  = Membership.getDHMacKey(senderId, ackSender);
            if (pk == null || remoteKey == null) return false;

            byte[] payload = payloadBytes(ackSender, rmsg.getAckSeq(), new byte[0]);
            boolean macOk  = Arrays.equals(CryptoUtils.hmac(payload, remoteKey), rmsg.getMac().toByteArray());
            boolean sigOk  = CryptoUtils.verify(payload, rmsg.getSignature().toByteArray(), pk);
            return macOk && sigOk;
        }
    }

    /**
     * Block on {@code listenPort} until one valid, authenticated, non-replayed
     * message arrives, send back an authenticated ACK, and return the message.
     *
     * Flow:
     *  1. {@link PerfectLink#pDeliver} → raw receive + replay check
     *  2. Verify HMAC + ECDSA signature on the data message
     *  3. Build authenticated ACK and send it one-shot via {@link FairLossLink}
     *     (no retry: if the ACK is lost the sender's StubbornLink retransmits
     *     the data message, which triggers a fresh ACK)
     */
    public Message aplReceive(DatagramSocket socket, String myId, PrivateKey mySk, byte[] myMacKey) throws Exception {
        StubbornLink.Received received = pl.pDeliver(socket); // replay-checked
        Message msg = received.msg();

            String senderId  = msg.getSenderId();
            PublicKey pk     = Membership.getPublicKey(senderId);
            byte[] dhMacKey  = Membership.getDHMacKey(myId, senderId);
            if (pk == null || dhMacKey == null) throw new SecurityException("unknown sender: " + senderId);

        byte[] payload  = payloadBytes(senderId, msg.getSeq(), msg.getMsg().toByteArray());
        boolean macOk   = Arrays.equals(CryptoUtils.hmac(payload, dhMacKey), msg.getMac().toByteArray());
        boolean sigOk   = CryptoUtils.verify(payload, msg.getSignature().toByteArray(), pk);
        if (!macOk || !sigOk) throw new SecurityException("auth failed");

        // Send authenticated ACK back one-shot to the sender's address/port
        long ackSeq       = msg.getSeq();
        byte[] ackPayload = payloadBytes(myId, ackSeq, ByteString.EMPTY.toByteArray());
        byte[] ackMac     = CryptoUtils.hmac(ackPayload, dhMacKey);
        byte[] ackSig     = CryptoUtils.sign(ackPayload, mySk);
        Message ack       = createAckMessage(myId, ackSeq, ackMac, ackSig);

        fll.flSend(socket, received.srcAddr().getHostAddress(), received.srcPort(), ack.toByteArray());

        return msg;
    }

    // -------------------------------------------------------------------------
    // Backward-compatible static shims
    // (HotStuffImpl and NetworkReliabilityTest call these directly)
    // -------------------------------------------------------------------------

    public static boolean sendWithAck(String host, int port, byte[] content, String senderId,
                                       PrivateKey sk, byte[] macKey, int timeoutMs) throws Exception {
        return createDefault().aplSend(host, port, content, senderId, sk, macKey, timeoutMs);
    }

    public static Message receiveAndAck(DatagramSocket socket, String myId,
                                         PrivateKey mySk, byte[] myMacKey) throws Exception {
        return createDefault().aplReceive(socket, myId, mySk, myMacKey);
    }
}