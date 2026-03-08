package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import pt.tecnico.depchain.membership.Membership;

import java.net.DatagramSocket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainLoop implements Runnable {
    private final HotStuffImpl hotStuff;
    private final ExecutorService executorService;
    private final int listenPort;
    private volatile boolean running;
    private DatagramSocket socket; 

    public MainLoop(HotStuffImpl hotStuff, int listenPort) {
        this.hotStuff = hotStuff;
        this.listenPort = listenPort;
        this.executorService = Executors.newFixedThreadPool(4);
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
                try {
                    final byte[] data = AuthenticatedPerfectLink.receiveAndAck(
                        socket,
                        hotStuff.getId(),
                        hotStuff.getPrivateKey()
                    ).getMsg().toByteArray();

                    executorService.submit(() -> {
                        try {
                            hotStuff.onReceive(data);
                            System.out.println("Processed message of size " + data.length + " bytes");
                        } catch (Exception e) {
                            System.err.println("Error processing message: " + e.getMessage());
                            e.printStackTrace();
                        }
                    });
                } catch (Exception e) {
                    if (running) { // Only log errors if the loop is still running
                        System.err.println("Error in MainLoop receive: " + e.getMessage());
                        e.printStackTrace();
                    }
                }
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

    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return executorService.awaitTermination(timeout, unit);
    }
}