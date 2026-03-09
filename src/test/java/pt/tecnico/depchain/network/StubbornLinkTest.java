package pt.tecnico.depchain.network;

import depchain.Message;
import com.google.protobuf.ByteString;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.net.DatagramPacket;
import java.net.DatagramSocket;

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

    /** Helper: receive one UDP datagram on {@code sock} and discard it. */
    private static void dropOne(DatagramSocket sock) throws Exception {
        DatagramPacket p = new DatagramPacket(new byte[8192], 8192);
        sock.receive(p);
    }

    /** Helper: receive one datagram on {@code sock} and send {@code ackSeq} back. */
    private static void receiveAndAck(DatagramSocket sock, long ackSeq) throws Exception {
        DatagramPacket p = new DatagramPacket(new byte[8192], 8192);
        sock.receive(p);
        byte[] ackBytes = buildAck(ackSeq).toByteArray();
        sock.send(new DatagramPacket(ackBytes, ackBytes.length, p.getAddress(), p.getPort()));
    }

    // -------------------------------------------------------------------------

    @Test
    void returnsAckOnFirstAttempt() throws Exception {
        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);
        final long seq = 1L;

        try (DatagramSocket serverSock = new DatagramSocket(0)) {
            serverSock.setSoTimeout(5000);
            int serverPort = serverSock.getLocalPort();

            Thread server = new Thread(() -> {
                try { receiveAndAck(serverSock, seq); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            server.setDaemon(true);
            server.start();

            try (DatagramSocket clientSock = new DatagramSocket()) {
                Message ack = sl.stubbornSend(clientSock, "localhost", serverPort,
                        buildData("hello", seq), seq, 1000);
                assertNotNull(ack, "stubbornSend must return a non-null ACK on first attempt");
                assertTrue(ack.getAck());
                assertEquals(seq, ack.getAckSeq());
            }
            server.join(3000);
        }
    }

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
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            server.setDaemon(true);
            server.start();

            try (DatagramSocket clientSock = new DatagramSocket()) {
                Message ack = sl.stubbornSend(clientSock, "localhost", serverPort,
                        buildData("retry-me", seq), seq, 300);
                assertNotNull(ack, "stubbornSend must return ACK even after " + dropsBeforeAck + " dropped packets");
                assertEquals(seq, ack.getAckSeq());
            }
            server.join(5000);
        }
    }

    @Test
    void returnsNullWhenAllRetriesExhausted() throws Exception {
        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);

        // Grab a free port then immediately release it — no server will listen there.
        int deadPort;
        try (DatagramSocket tmp = new DatagramSocket(0)) {
            deadPort = tmp.getLocalPort();
        }

        try (DatagramSocket clientSock = new DatagramSocket()) {
            // timeoutMs=50 → worst case 15 × 50 ms = 750 ms
            Message ack = sl.stubbornSend(clientSock, "localhost", deadPort,
                    buildData("lost", 99L), 99L, 50);
            assertNull(ack, "stubbornSend must return null when all retries are exhausted");
        }
    }
}
