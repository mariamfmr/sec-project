package pt.tecnico.depchain.network;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.ByteString;
import depchain.Message;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import org.junit.jupiter.api.Test;

// Builds an ACK message carrying the acknowledged sequence number.
class StubbornLinkTest {
    private static Message buildAck(long ackSeq) {
        return Message.newBuilder()
            .setAck(true)
            .setAckSeq(ackSeq)
            .setSenderId("server")
            .setMsg(ByteString.EMPTY)
            .setMac(ByteString.EMPTY)
            .setSignature(ByteString.EMPTY)
            .build();
    }

    // Builds a data message with sender, payload, and sequence fields.
    private static Message buildData(String content, long seq) {
        return Message.newBuilder()
            .setAck(false)
            .setSeq(seq)
            .setMsg(ByteString.copyFromUtf8(content))
            .setSenderId("client")
            .setMac(ByteString.EMPTY)
            .setSignature(ByteString.EMPTY)
            .build();
    }

    // Receives and discards a single UDP datagram from the socket.
    private static void dropOne(DatagramSocket sock) throws Exception {
        DatagramPacket p = new DatagramPacket(new byte[8192], 8192);
        sock.receive(p);
    }

    // Receives one datagram and replies to its sender with an ACK for the given sequence.
    private static void receiveAndAck(DatagramSocket sock, long ackSeq) throws Exception {
        DatagramPacket p = new DatagramPacket(new byte[8192], 8192);
        sock.receive(p);
        byte[] ackBytes = buildAck(ackSeq).toByteArray();
        sock.send(new DatagramPacket(ackBytes, ackBytes.length, p.getAddress(), p.getPort()));
    }

    // Verifies stubbornSend succeeds immediately when the first attempt is acknowledged.
    @Test
    void returnsAckOnFirstAttempt() throws Exception {
        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);
        final long seq = 1L;

        try (DatagramSocket serverSock = new DatagramSocket(0)) {
            serverSock.setSoTimeout(5000);
            int serverPort = serverSock.getLocalPort();

            Thread server = new Thread(() -> {
                try {
                    receiveAndAck(serverSock, seq);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            server.setDaemon(true);
            server.start();

            try (DatagramSocket clientSock = new DatagramSocket()) {
                Message ack = sl.stubbornSend(clientSock, "localhost", serverPort, buildData("hello", seq), seq, 1000);
                assertNotNull(ack, "stubbornSend must return a non-null ACK on first attempt");
                assertTrue(ack.getAck());
                assertEquals(seq, ack.getAckSeq());
            }
            server.join(3000);
        }
    }

    // Verifies stubbornSend retries dropped packets and eventually returns an ACK.
    @Test
    void returnsAckAfterRetries() throws Exception {
        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);
        final long seq = 2L;
        final int dropsBeforeAck = 3;

        try (DatagramSocket serverSock = new DatagramSocket(0)) {
            serverSock.setSoTimeout(10000);
            int serverPort = serverSock.getLocalPort();

            Thread server = new Thread(() -> {
                try {
                    for (int i = 0; i < dropsBeforeAck; i++) dropOne(serverSock);
                    receiveAndAck(serverSock, seq);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            server.setDaemon(true);
            server.start();

            try (DatagramSocket clientSock = new DatagramSocket()) {
                Message ack =
                    sl.stubbornSend(clientSock, "localhost", serverPort, buildData("retry-me", seq), seq, 300);
                assertNotNull(ack, "stubbornSend must return ACK even after " + dropsBeforeAck + " dropped packets");
                assertEquals(seq, ack.getAckSeq());
            }
            server.join(5000);
        }
    }

    // Verifies stubbornSend returns null when no ACK is received after all retries.
    @Test
    void returnsNullWhenAllRetriesExhausted() throws Exception {
        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);

        int deadPort;
        try (DatagramSocket tmp = new DatagramSocket(0)) {
            deadPort = tmp.getLocalPort();
        }

        try (DatagramSocket clientSock = new DatagramSocket()) {
            Message ack = sl.stubbornSend(clientSock, "localhost", deadPort, buildData("lost", 99L), 99L, 50);
            assertNull(ack, "stubbornSend must return null when all retries are exhausted");
        }
    }
}
