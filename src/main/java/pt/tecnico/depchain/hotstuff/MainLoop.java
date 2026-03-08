package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import pt.tecnico.depchain.membership.Membership;

import java.net.DatagramSocket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainLoop implements Runnable {
    private final HotStuffImpl hotStuff;
    private final ExecutorService executorService;
    private final int listenPort;
    private boolean running;
    private DatagramSocket socket; 

    public MainLoop(HotStuffImpl hotStuff, int listenPort) {
        this.hotStuff = hotStuff;
        this.listenPort = listenPort;
        this.executorService = Executors.newFixedThreadPool(4); // TODO
        this.running = true;
    }

    public HotStuffImpl getHotStuff() {
        return hotStuff;
    }

    @Override
    public void run() {
        try {
            socket = new DatagramSocket(listenPort); 
            System.out.println("Node listening on port: " + listenPort);

            while (running) {
                executorService.submit(() -> {
                    try {
                        // Receive and process messages
                        byte[] data = AuthenticatedPerfectLink.receiveAndAck(
                            socket,
                            hotStuff.getId(),
                            hotStuff.getPrivateKey(),
                            Membership.getDHMacKey(hotStuff.getId(), hotStuff.currentLeaderId()) // Use DH MAC key
                        ).getMsg().toByteArray();

                        hotStuff.onReceive(data);
                    } catch (Exception e) {
                        if (running) { // Only log errors if the loop is still running
                            System.err.println("Error processing message: " + e.getMessage());
                            e.printStackTrace();
                        }
                    }
                });
            }
        } catch (Exception e) {
            if (running) { // Only log errors if the loop is still running
                System.err.println("Error in MainLoop: " + e.getMessage());
                e.printStackTrace();
            }
        } finally {
            executorService.shutdown();
            if (socket != null && !socket.isClosed()) {
                socket.close(); // Ensure the socket is closed
            }
            System.out.println("MainLoop stopped.");
        }
    }

    public void stop() {
        this.running = false;
        if (socket != null && !socket.isClosed()) {
            socket.close(); // Close the socket to unblock receive()
        }
        executorService.shutdownNow();
    }
}