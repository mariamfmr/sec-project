package pt.tecnico.depchain.network;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * FairLossLink: bottom-most network layer.
 *
 * Provides raw UDP send/receive with no retries, no authentication, and no
 * de-duplication.
 *
 * Properties: 
 *  -Fair-loss: every message sent infinitely often is eventually received.
 *  - Finite duplication: a message is not duplicated infinitely many times.
 *  - No creation: no message is delivered that was never sent.
 */
public final class FairLossLink {
    static final int BYTE_SIZE = 65507;

    FairLossLink() {}

    // Send data as a single UDP datagram to host:port using the supplied socket.
    public void flSend(DatagramSocket sock, String host, int port, byte[] data) throws Exception {
        DatagramPacket packet = new DatagramPacket(data, data.length, InetAddress.getByName(host), port);
        sock.send(packet);
    }

    // Block until a datagram arrives on {socket and return the packet.
    public DatagramPacket flReceive(DatagramSocket sock) throws Exception {
        byte[] buf = new byte[BYTE_SIZE];
        DatagramPacket packet = new DatagramPacket(buf, buf.length);
        sock.receive(packet);
        return packet;
    }
}
