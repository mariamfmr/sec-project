package pt.tecnico.depchain.network;

import depchain.Message;

public class NetworkLinkTest {
    public static void main(String[] args) throws Exception {
        // Start receiver in a separate thread
        Thread receiverThread = new Thread(() -> {
            try {
                Message received = NetworkLink.receive(9000);
                System.out.println("Received: " + received.getMsg());
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        receiverThread.start();

        // Give the receiver time to start
        Thread.sleep(500);

        // Send a message
        NetworkLink.send("localhost", 9000, "Hello DepChain!");

        // Wait for receiver to finish
        receiverThread.join();
    }
}