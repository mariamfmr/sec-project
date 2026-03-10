package pt.tecnico.depchain.network;

import static org.junit.jupiter.api.Assertions.*;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

// Validates loopback send/receive returns the exact payload and sender address.
class FairLossLinkTest {
    @Test
    void sendAndReceiveLoopback() throws Exception {
        FairLossLink fll = new FairLossLink();
        byte[] payload = "hello-fairloss".getBytes();

        try (DatagramSocket serverSock = new DatagramSocket(0)) {
            int serverPort = serverSock.getLocalPort();
            serverSock.setSoTimeout(3000);

            CompletableFuture<Void> sender = CompletableFuture.runAsync(() -> {
                try (DatagramSocket clientSock = new DatagramSocket()) {
                    fll.flSend(clientSock, "localhost", serverPort, payload);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            DatagramPacket received = fll.flReceive(serverSock);
            byte[] data = Arrays.copyOf(received.getData(), received.getLength());

            assertArrayEquals(payload, data, "Received bytes must match sent bytes");
            assertNotNull(received.getAddress(), "Sender address must be populated");

            sender.get(3, TimeUnit.SECONDS);
        }
    }

    // Verifies received datagram preserves the sender's source port.
    @Test
    void receivedPacketCarriesSenderPort() throws Exception {
        FairLossLink fll = new FairLossLink();
        byte[] payload = "port-check".getBytes();

        try (DatagramSocket serverSock = new DatagramSocket(0); DatagramSocket clientSock = new DatagramSocket(0)) {
            int serverPort = serverSock.getLocalPort();
            int clientPort = clientSock.getLocalPort();
            serverSock.setSoTimeout(3000);

            CompletableFuture<Void> sender = CompletableFuture.runAsync(() -> {
                try {
                    fll.flSend(clientSock, "localhost", serverPort, payload);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            DatagramPacket received = fll.flReceive(serverSock);
            sender.get(3, TimeUnit.SECONDS);

            assertEquals(clientPort, received.getPort(), "Packet must carry the sender's source port");
        }
    }
}
