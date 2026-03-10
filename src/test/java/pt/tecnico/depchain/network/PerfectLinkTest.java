package pt.tecnico.depchain.network;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.ByteString;
import depchain.Message;
import java.net.DatagramSocket;
import org.junit.jupiter.api.Test;

// Builds a protobuf test message with sender, sequence number, and payload content.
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

    // Verifies PerfectLink delivers messages even when they arrive out of sequence order.
    @Test
    void pDeliverAcceptsMessagesInAnyOrder() throws Exception {
        String senderId = "pl-order-" + System.nanoTime();

        Message msg1 = buildMsg(senderId, 10L, "first");
        Message msg2 = buildMsg(senderId, 5L, "second");

        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);
        PerfectLink pl = new PerfectLink(sl);

        try (DatagramSocket serverSock = new DatagramSocket(0); DatagramSocket clientSock = new DatagramSocket()) {
            serverSock.setSoTimeout(3000);
            int serverPort = serverSock.getLocalPort();

            fll.flSend(clientSock, "localhost", serverPort, msg1.toByteArray());
            fll.flSend(clientSock, "localhost", serverPort, msg2.toByteArray());

            StubbornLink.Received first = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(10L, first.msg().getSeq());

            StubbornLink.Received second = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(5L, second.msg().getSeq());
        }
    }

    // Verifies duplicate deliveries with the same sender and sequence are rejected.
    @Test
    void pDeliverRejectsDuplicateSenderSeq() throws Exception {
        String senderId = "pl-dup-" + System.nanoTime();
        Message msg = buildMsg(senderId, 42L, "hello");

        FairLossLink fll = new FairLossLink();
        StubbornLink sl = new StubbornLink(fll);
        PerfectLink pl = new PerfectLink(sl);

        try (DatagramSocket serverSock = new DatagramSocket(0); DatagramSocket clientSock = new DatagramSocket()) {
            serverSock.setSoTimeout(3000);
            int serverPort = serverSock.getLocalPort();

            fll.flSend(clientSock, "localhost", serverPort, msg.toByteArray());
            fll.flSend(clientSock, "localhost", serverPort, msg.toByteArray());

            StubbornLink.Received first = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(42L, first.msg().getSeq());

            assertThrows(SecurityException.class,
                         ()
                             -> pl.pDeliver(serverSock, "test-receiver"),
                         "pDeliver must throw SecurityException for a duplicate (senderId, seq)");
        }
    }
}
