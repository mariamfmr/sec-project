package pt.tecnico.depchain.network;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * FairLossLink — bottom-most network layer.
 *
 * Provides raw UDP send/receive with no retries, no authentication, and no
 * de-duplication. All higher-level guarantees are added by the layers above.
 *
 * Properties guaranteed by the underlying OS UDP stack:
 *  - Fair-loss: every message sent infinitely often is eventually received.
 *  - Finite duplication: a message is not duplicated infinitely many times.
 *  - No creation: no message is delivered that was never sent.
 */
public final class FairLossLink {

    static final int BYTE_SIZE = 8192;

    // Package-private so StubbornLink can use the same constant.
    FairLossLink() {}

    /**
     * Send {@code data} as a single UDP datagram to {@code host:port} using
     * the supplied socket. No ACK is expected; this returns immediately after
     * the OS has accepted the datagram.
     */
    public void flSend(DatagramSocket sock, String host, int port, byte[] data) throws Exception {
        DatagramPacket packet = new DatagramPacket(data, data.length, InetAddress.getByName(host), port);
        sock.send(packet);
    }

    /**
     * Block until a datagram arrives on {@code sock} and return the packet.
     * The returned packet contains the raw bytes AND the sender's address/port.
     * Caller must respect any {@code SO_TIMEOUT} set on the socket.
     */
    public DatagramPacket flReceive(DatagramSocket sock) throws Exception {
        byte[] buf = new byte[BYTE_SIZE];
        DatagramPacket packet = new DatagramPacket(buf, buf.length);
        sock.receive(packet);
        return packet;
    }
}
