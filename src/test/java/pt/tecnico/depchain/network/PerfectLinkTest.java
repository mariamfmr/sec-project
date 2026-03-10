package pt.tecnico.depchain.network;

import depchain.Message;
import com.google.protobuf.ByteString;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.net.DatagramSocket;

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

    @Test
    void pDeliverAcceptsMessagesInAnyOrder() throws Exception {
        String senderId = "pl-order-" + System.nanoTime();

        Message msg1 = buildMsg(senderId, 10L, "first");
        Message msg2 = buildMsg(senderId, 5L,  "second");

        FairLossLink fll = new FairLossLink();
        StubbornLink sl  = new StubbornLink(fll);
        PerfectLink  pl  = new PerfectLink(sl);

        try (DatagramSocket serverSock = new DatagramSocket(0);
             DatagramSocket clientSock = new DatagramSocket()) {

            serverSock.setSoTimeout(3000);
            int serverPort = serverSock.getLocalPort();

            fll.flSend(clientSock, "localhost", serverPort, msg1.toByteArray());
            fll.flSend(clientSock, "localhost", serverPort, msg2.toByteArray());

            StubbornLink.Received first = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(10L, first.msg().getSeq());

            // Out-of-order lower seq must also be accepted
            StubbornLink.Received second = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(5L, second.msg().getSeq());
        }
    }

    @Test
    void pDeliverRejectsDuplicateSenderSeq() throws Exception {
        String senderId = "pl-dup-" + System.nanoTime();
        Message msg = buildMsg(senderId, 42L, "hello");

        FairLossLink fll = new FairLossLink();
        StubbornLink sl  = new StubbornLink(fll);
        PerfectLink  pl  = new PerfectLink(sl);

        try (DatagramSocket serverSock = new DatagramSocket(0);
             DatagramSocket clientSock = new DatagramSocket()) {

            serverSock.setSoTimeout(3000);
            int serverPort = serverSock.getLocalPort();

            // Send the same (senderId, seq) twice
            fll.flSend(clientSock, "localhost", serverPort, msg.toByteArray());
            fll.flSend(clientSock, "localhost", serverPort, msg.toByteArray());

            // First delivery must succeed
            StubbornLink.Received first = pl.pDeliver(serverSock, "test-receiver");
            assertEquals(42L, first.msg().getSeq());

            // Second delivery of the exact same (senderId, seq) must be rejected
            assertThrows(SecurityException.class,
                    () -> pl.pDeliver(serverSock, "test-receiver"),
                    "pDeliver must throw SecurityException for a duplicate (senderId, seq)");
        }
    }
}
