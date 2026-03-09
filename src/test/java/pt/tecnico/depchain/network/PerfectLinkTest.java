package pt.tecnico.depchain.network;

import depchain.Message;
import com.google.protobuf.ByteString;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.net.DatagramSocket;

import pt.tecnico.depchain.membership.Membership;

class PerfectLinkTest {

    private static Message buildMsg(String senderId, long seq, String content) {
        return Message.newBuilder()
                .setAck(false)
                .setSeq(seq)
                .setSenderId(senderId)
                .setMsg(ByteString.copyFromUtf8(content))
                .setMac(ByteString.EMPTY)
                .setSignature(ByteString.EMPTY)
                .build();
    }

    // -------------------------------------------------------------------------
    // Direct Membership.isReplay unit tests — no sockets needed
    // -------------------------------------------------------------------------

    @Test
    void isReplayReturnsFalseForFreshSeq() {
        String id = "pl-fresh-" + System.nanoTime();
        assertFalse(Membership.isReplay("test-receiver", id, 1L), "First-seen seq must not be flagged as replay");
    }

    @Test
    void isReplayReturnsTrueForRepeatedSeq() {
        String id = "pl-repeat-" + System.nanoTime();
        assertFalse(Membership.isReplay("test-receiver", id, 5L), "First delivery of seq=5 must be accepted");
        assertTrue(Membership.isReplay("test-receiver", id, 5L),  "Repeated seq=5 must be flagged as replay");
    }

    @Test
    void isReplayReturnsTrueForOldSeq() {
        String id = "pl-old-" + System.nanoTime();
        assertFalse(Membership.isReplay("test-receiver", id, 10L), "seq=10 must be accepted");
        assertTrue(Membership.isReplay("test-receiver", id, 9L),   "seq=9 (older) must be flagged as replay");
    }

    // -------------------------------------------------------------------------
    // pDeliver replay rejection — uses real UDP socket
    // -------------------------------------------------------------------------

    @Test
    void pDeliverRejectsReplay() throws Exception {
        // Unique senderId per test run to avoid LAST_SEQS pollution across tests
        String senderId = "pl-deliver-" + System.nanoTime();
        long seq = 42L;

        Message msg = buildMsg(senderId, seq, "replay-check");

        FairLossLink fll = new FairLossLink();
        StubbornLink sl  = new StubbornLink(fll);
        PerfectLink  pl  = new PerfectLink(sl);

        try (DatagramSocket serverSock = new DatagramSocket(0);
             DatagramSocket clientSock = new DatagramSocket()) {

            serverSock.setSoTimeout(3000);
            int serverPort = serverSock.getLocalPort();
            byte[] data = msg.toByteArray();

            // Send the same message twice — both land in the socket's receive buffer
            fll.flSend(clientSock, "localhost", serverPort, data);
            fll.flSend(clientSock, "localhost", serverPort, data);

            // First delivery must succeed
            StubbornLink.Received first = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(seq, first.msg().getSeq());
            assertEquals(senderId, first.msg().getSenderId());

            // Second delivery of the same seq must be rejected
            assertThrows(SecurityException.class, () -> pl.pDeliver(serverSock, "test-receiver"),
                    "pDeliver must throw SecurityException for a replayed sequence number");
        }
    }
}
