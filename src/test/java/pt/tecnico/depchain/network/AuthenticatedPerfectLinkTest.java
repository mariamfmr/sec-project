package pt.tecnico.depchain.network;

import depchain.Message;
import com.google.protobuf.ByteString;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.net.DatagramSocket;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.concurrent.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthenticatedPerfectLinkTest {

    private static final String CSV  = "src/main/java/pt/tecnico/depchain/membership/membership.csv";
    private static final String JKS  = "src/main/java/pt/tecnico/depchain/keys/truststore.jks";
    private static final String PASS = "changeit";

    @BeforeAll
    static void setupMembership() throws Exception {
        Membership.loadCsvFile(CSV, false);
        Membership.loadKeyStore(JKS, PASS);
        for (String id : new String[]{"replica1", "replica2", "replica3", "replica4"}) {
            Membership.buildDHMacKeys(id, Membership.getPrivateKey(id));
        }
    }

    /**
     * Clear the static LAST_SEQS watermark table after this class finishes.
     *
     * The tamper tests route messages through aplReceive, which calls
     * pDeliver → isReplay BEFORE auth is checked. This advances
     * LAST_SEQS["replica1"] to ~999M. If HotStuffIntegrationTest runs next
     * in the same JVM, replica1 starts sending from seq=1, which isReplay
     * then rejects (1 ≤ 999M). Clearing LAST_SEQS here resets the watermarks
     * so the integration tests get a clean slate.
     */
    @AfterAll
    static void resetLastSeqs() throws Exception {
        java.lang.reflect.Field f = Membership.class.getDeclaredField("LAST_SEQS");
        f.setAccessible(true);
        ((java.util.concurrent.ConcurrentHashMap<?, ?>) f.get(null)).clear();
    }

    // -------------------------------------------------------------------------
    // Static helper tests — no Membership, no sockets
    // -------------------------------------------------------------------------

    @Test
    @Order(1)
    void payloadBytesHasCorrectLayout() {
        String senderId = "nodeX";
        long seq = 42L;
        byte[] content = "data".getBytes();

        byte[] payload = AuthenticatedPerfectLink.payloadBytes(senderId, seq, content);
        String prefix = new String(payload, 0, "nodeX|42|".length());
        byte[] suffix = Arrays.copyOfRange(payload, "nodeX|42|".length(), payload.length);

        assertEquals("nodeX|42|", prefix, "Payload must start with 'senderId|seq|'");
        assertArrayEquals(content, suffix, "Payload suffix must equal the message content");
    }

    @Test
    @Order(2)
    void createAckMessageHasCorrectFields() {
        byte[] mac = {1, 2, 3};
        byte[] sig = {4, 5, 6};
        Message ack = AuthenticatedPerfectLink.createAckMessage("replica1", 7L, mac, sig);

        assertTrue(ack.getAck());
        assertEquals(7L, ack.getAckSeq());
        assertEquals("replica1", ack.getSenderId());
        assertArrayEquals(mac, ack.getMac().toByteArray());
        assertArrayEquals(sig, ack.getSignature().toByteArray());
    }

    @Test
    @Order(3)
    void buildAuthenticatedMessageVerifiesWithFreshKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();
        byte[] hmacKey = CryptoUtils.generateHmacKey();

        byte[] content = "test-content".getBytes();
        String senderId = "tester";
        long seq = 1L;

        Message msg = AuthenticatedPerfectLink.buildAuthenticatedMessage(
                content, seq, senderId, kp.getPrivate(), hmacKey);

        byte[] payload = AuthenticatedPerfectLink.payloadBytes(senderId, seq, content);
        assertTrue(Arrays.equals(CryptoUtils.hmac(payload, hmacKey), msg.getMac().toByteArray()),
                "HMAC must verify");
        assertTrue(CryptoUtils.verify(payload, msg.getSignature().toByteArray(), kp.getPublic()),
                "ECDSA signature must verify");
        assertArrayEquals(content, msg.getMsg().toByteArray());
        assertEquals(seq, msg.getSeq());
        assertEquals(senderId, msg.getSenderId());
    }

    // -------------------------------------------------------------------------
    // Helpers for instance-level tests
    // -------------------------------------------------------------------------

    /**
     * Builds a fully valid authenticated Message from "replica1" using the
     * ECDH-derived key shared with "replica2" (i.e. the key aplReceive will use
     * when myId="replica2").
     */
    private static Message buildValidMsg(long seq, byte[] content) throws Exception {
        PrivateKey sk1  = Membership.getPrivateKey("replica1");
        byte[] dhKey    = Membership.getDHMacKey("replica2", "replica1");
        return AuthenticatedPerfectLink.buildAuthenticatedMessage(
                content, seq, "replica1", sk1, dhKey);
    }

    private static void sendToPort(int port, Message msg) throws Exception {
        try (DatagramSocket client = new DatagramSocket()) {
            new FairLossLink().flSend(client, "localhost", port, msg.toByteArray());
        }
    }

    // -------------------------------------------------------------------------
    // APL receive auth-failure tests
    // -------------------------------------------------------------------------

    @Test
    @Order(4)
    void aplReceiveRejectsUnknownSender() throws Exception {
        Message malicious = Message.newBuilder()
                .setAck(false).setSeq(1L)
                .setSenderId("completely-unknown")
                .setMsg(ByteString.copyFromUtf8("evil"))
                .setMac(ByteString.EMPTY)
                .setSignature(ByteString.EMPTY)
                .build();

        AuthenticatedPerfectLink apl = AuthenticatedPerfectLink.createDefault();
        PrivateKey sk2 = Membership.getPrivateKey("replica2");

        try (DatagramSocket sock = new DatagramSocket(0)) {
            sock.setSoTimeout(3000);
            sendToPort(sock.getLocalPort(), malicious);
            assertThrows(SecurityException.class,
                    () -> apl.aplReceive(sock, "replica2", sk2),
                    "aplReceive must reject messages from unknown senders");
        }
    }

    @Test
    @Order(5)
    void aplReceiveRejectsTamperedMac() throws Exception {
        // Use a very large seq to avoid LAST_SEQS watermark collisions with other tests
        long seq = 999_000_001L;
        Message valid = buildValidMsg(seq, "tamper-mac".getBytes());

        byte[] bad = valid.getMac().toByteArray().clone();
        bad[0] ^= 0xFF;
        Message tampered = valid.toBuilder().setMac(ByteString.copyFrom(bad)).build();

        AuthenticatedPerfectLink apl = AuthenticatedPerfectLink.createDefault();
        PrivateKey sk2 = Membership.getPrivateKey("replica2");

        try (DatagramSocket sock = new DatagramSocket(0)) {
            sock.setSoTimeout(3000);
            sendToPort(sock.getLocalPort(), tampered);
            assertThrows(SecurityException.class,
                    () -> apl.aplReceive(sock, "replica2", sk2),
                    "aplReceive must reject a message with a tampered MAC");
        }
    }

    @Test
    @Order(6)
    void aplReceiveRejectsBadSignature() throws Exception {
        long seq = 999_000_002L;
        Message valid = buildValidMsg(seq, "tamper-sig".getBytes());

        // Use a signature produced by a freshly generated wrong key — valid DER,
        // wrong signer — so CryptoUtils.verify returns false cleanly.
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] payload  = AuthenticatedPerfectLink.payloadBytes("replica1", seq, "tamper-sig".getBytes());
        byte[] wrongSig = CryptoUtils.sign(payload, kpg.generateKeyPair().getPrivate());
        Message tampered = valid.toBuilder().setSignature(ByteString.copyFrom(wrongSig)).build();

        AuthenticatedPerfectLink apl = AuthenticatedPerfectLink.createDefault();
        PrivateKey sk2 = Membership.getPrivateKey("replica2");

        try (DatagramSocket sock = new DatagramSocket(0)) {
            sock.setSoTimeout(3000);
            sendToPort(sock.getLocalPort(), tampered);
            assertThrows(SecurityException.class,
                    () -> apl.aplReceive(sock, "replica2", sk2),
                    "aplReceive must reject a message with a bad signature");
        }
    }

    // -------------------------------------------------------------------------
    // Full APL round-trip
    // -------------------------------------------------------------------------

    @Test
    @Order(7)
    void aplSendReceiveHappyPath() throws Exception {
        byte[] content = "apl-round-trip".getBytes();

        try (DatagramSocket serverSock = new DatagramSocket(0)) {
            serverSock.setSoTimeout(5000);
            int serverPort = serverSock.getLocalPort();

            // Re-register replica1 at the ephemeral port so aplSend's getId lookup works
            Membership.register("replica1", "localhost", serverPort);

            PrivateKey sk1 = Membership.getPrivateKey("replica1");
            PrivateKey sk2 = Membership.getPrivateKey("replica2");

            AuthenticatedPerfectLink serverApl = AuthenticatedPerfectLink.createDefault();
            AuthenticatedPerfectLink clientApl = AuthenticatedPerfectLink.createDefault();

            // Server receives on a background thread
            CompletableFuture<Message> serverFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return serverApl.aplReceive(serverSock, "replica1", sk1);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            Thread.sleep(150); // let server block on receive

            // Client sends from replica2 → replica1 (ephemeral port)
            boolean acked = clientApl.aplSend("localhost", serverPort, content, "replica2", sk2, 2000);

            Message received = serverFuture.get(5, TimeUnit.SECONDS);

            assertTrue(acked, "aplSend must return true when the ACK is authenticated");
            assertEquals("replica2", received.getSenderId());
            assertArrayEquals(content, received.getMsg().toByteArray());
        }
    }
}
