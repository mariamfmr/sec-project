package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import java.net.DatagramSocket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainLoop implements Runnable {
    private final HotStuffImpl hotStuff;
    private final ExecutorService executorService;
    private final int listenPort;
    private boolean running;

    public MainLoop(HotStuffImpl hotStuff, int listenPort) {
        this.hotStuff = hotStuff;
        this.listenPort = listenPort;
        this.executorService = Executors.newFixedThreadPool(4); // 4 threads for 4 nodes
        this.running = true;
    }

    @Override
    public void run() {
        try (DatagramSocket socket = new DatagramSocket(listenPort)) {
            System.out.println("Node listening on port: " + listenPort);

            while (running) {
                executorService.submit(() -> {
                    try {
                        byte[] data = AuthenticatedPerfectLink.receiveAndAck(socket, hotStuff.getId(), hotStuff.getPrivateKey(), hotStuff.getMacKey()).getMsg().toByteArray();
                        hotStuff.onReceive(data);
                    } catch (Exception e) {
                        System.err.println("Error processing message: " + e.getMessage());
                        e.printStackTrace();
                    }
                });
            }
        } catch (Exception e) {
            System.err.println("Error in MainLoop: " + e.getMessage());
            e.printStackTrace();
        } finally {
            executorService.shutdown();
        }
    }

    public void stop() {
        this.running = false;
        executorService.shutdownNow();
    }
}