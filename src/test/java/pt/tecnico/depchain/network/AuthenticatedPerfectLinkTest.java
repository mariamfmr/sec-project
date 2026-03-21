package pt.tecnico.depchain.network;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.ByteString;
import depchain.Message;
import java.net.DatagramSocket;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthenticatedPerfectLinkTest {
    private static final String CSV = "src/main/java/pt/tecnico/depchain/membership/membership.csv";
    private static final String JKS = "src/main/java/pt/tecnico/depchain/keys/truststore.jks";
    private static final String PASS = "changeit";

    // Initialize membership state and DH MAC keys used by authenticated link tests.
    @BeforeAll
    static void setupMembership() throws Exception {
        Membership.loadCsvFile(CSV, false);
        Membership.loadKeyStore(JKS, PASS);
        for (String id : new String[] {"replica1", "replica2", "replica3", "replica4"}) {
            Membership.buildDHMacKeys(id, Membership.getPrivateKey(id));
        }
    }

    // -------------------------------------------------------------------------
    // Static helper tests: no Membership, no sockets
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

    // Ensures ACK messages are created with all metadata and cryptographic fields preserved.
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

    // Confirms generated authenticated messages validate with matching HMAC and signature.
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

        Message msg =
            AuthenticatedPerfectLink.buildAuthenticatedMessage(content, seq, senderId, kp.getPrivate(), hmacKey);

        byte[] payload = AuthenticatedPerfectLink.payloadBytes(senderId, seq, content);
        assertTrue(Arrays.equals(CryptoUtils.hmac(payload, hmacKey), msg.getMac().toByteArray()), "HMAC must verify");
        assertTrue(CryptoUtils.verify(payload, msg.getSignature().toByteArray(), kp.getPublic()),
                   "ECDSA signature must verify");
        assertArrayEquals(content, msg.getMsg().toByteArray());
        assertEquals(seq, msg.getSeq());
        assertEquals(senderId, msg.getSenderId());
    }

    
    // Builds a valid replica1 message authenticated with the replica2-replica1 shared MAC key.
    private static Message buildValidMsg(long seq, byte[] content) throws Exception {
        PrivateKey sk1 = Membership.getPrivateKey("replica1");
        byte[] dhKey = Membership.getDHMacKey("replica2", "replica1");
        return AuthenticatedPerfectLink.buildAuthenticatedMessage(content, seq, "replica1", sk1, dhKey);
    }
    
    // Sends a serialized protobuf message over UDP to the provided local test port.
    private static void sendToPort(int port, Message msg) throws Exception {
        try (DatagramSocket client = new DatagramSocket()) {
            new FairLossLink().flSend(client, "localhost", port, msg.toByteArray());
        }
    }

    // Verifies aplReceive rejects packets whose senderId is not part of membership.
    @Test
    @Order(4)
    void aplReceiveRejectsUnknownSender() throws Exception {
        Message malicious = Message.newBuilder()
                                .setAck(false)
                                .setSeq(1L)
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
            assertThrows(
                SecurityException.class,
                () -> apl.aplReceive(sock, "replica2", sk2), "aplReceive must reject messages from unknown senders");
        }
    }

    // Verifies aplReceive rejects packets with a valid structure but an invalid MAC.
    @Test
    @Order(5)
    void aplReceiveRejectsTamperedMac() throws Exception {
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
            assertThrows(
                SecurityException.class,
                () -> apl.aplReceive(sock, "replica2", sk2), "aplReceive must reject a message with a tampered MAC");
        }
    }

    // Verifies aplReceive rejects packets signed with a key that does not match the sender.
    @Test
    @Order(6)
    void aplReceiveRejectsBadSignature() throws Exception {
        long seq = 999_000_002L;
        Message valid = buildValidMsg(seq, "tamper-sig".getBytes());

        // Use a signature produced by a freshly generated wrong key: valid DER,
        // wrong signer: so CryptoUtils.verify returns false cleanly.
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] payload = AuthenticatedPerfectLink.payloadBytes("replica1", seq, "tamper-sig".getBytes());
        byte[] wrongSig = CryptoUtils.sign(payload, kpg.generateKeyPair().getPrivate());
        Message tampered = valid.toBuilder().setSignature(ByteString.copyFrom(wrongSig)).build();

        AuthenticatedPerfectLink apl = AuthenticatedPerfectLink.createDefault();
        PrivateKey sk2 = Membership.getPrivateKey("replica2");

        try (DatagramSocket sock = new DatagramSocket(0)) {
            sock.setSoTimeout(3000);
            sendToPort(sock.getLocalPort(), tampered);
            assertThrows(
                SecurityException.class,
                () -> apl.aplReceive(sock, "replica2", sk2), "aplReceive must reject a message with a bad signature");
        }
    }

    // Verifies a full authenticated send/receive/ack round-trip between two replicas.
    @Test
    @Order(7)
    void aplSendReceiveHappyPath() throws Exception {
        // Exercises a full authenticated send/receive/ack round-trip between two replicas.
        byte[] content = "apl-round-trip".getBytes();

        try (DatagramSocket serverSock = new DatagramSocket(0)) {
            serverSock.setSoTimeout(5000);
            int serverPort = serverSock.getLocalPort();

            String selfAddress = Membership.getAddress("replica1");
            if (selfAddress == null) {
                selfAddress = "0xreplica1";
            }
            Membership.register("replica1", "localhost", serverPort, selfAddress);

            PrivateKey sk1 = Membership.getPrivateKey("replica1");
            PrivateKey sk2 = Membership.getPrivateKey("replica2");

            AuthenticatedPerfectLink serverApl = AuthenticatedPerfectLink.createDefault();
            AuthenticatedPerfectLink clientApl = AuthenticatedPerfectLink.createDefault();

            CompletableFuture<Message> serverFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return serverApl.aplReceive(serverSock, "replica1", sk1);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            Thread.sleep(150); 

            boolean acked = clientApl.aplSend("localhost", serverPort, content, "replica2", sk2, 2000);

            Message received = serverFuture.get(5, TimeUnit.SECONDS);

            assertTrue(acked, "aplSend must return true when the ACK is authenticated");
            assertEquals("replica2", received.getSenderId());
            assertArrayEquals(content, received.getMsg().toByteArray());
        }
    }
}
