package pt.tecnico.depchain.network;

import depchain.Message;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;

public class NetworkLink {

    public static void send(String host, int port, String content) throws Exception {
        Message message = Message.newBuilder().setMsg(content).build();
        byte[] data = message.toByteArray();
        DatagramPacket packet = new DatagramPacket(data, data.length, InetAddress.getByName(host), port);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.send(packet);
        }
    }

    public static Message receive(int port) throws Exception {
        byte[] buf = new byte[1024];
        try (DatagramSocket socket = new DatagramSocket(port)) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            socket.receive(packet);
            byte[] data = Arrays.copyOf(packet.getData(), packet.getLength());
            return Message.parseFrom(data);
        }
    }
}