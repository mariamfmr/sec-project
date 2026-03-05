package pt.tecnico.depchain.hotstuff;

import java.util.*;


public class MainLoop implements Runnable  {
    private boolean has_work;
    private List<Integer> all_participants;
    private Thread executorThread;
    private int round;
    
    public MainLoop(HotStuffNodeMain main) {
		this.has_work       = false;
        this.round          = 0;
        this.executorThread = new Thread(() -> executorLoop(), "MainLoop-Executor");
        this.executorThread.setDaemon(true);
        this.executorThread.start();
    }

    // Executor loop: waits for notifications (from wakeup()) and executes decided entries
    private void executorLoop() {

    }

    public synchronized void run() {
    while (true) {
        if(this.has_work) {
        }
        
        try {
			System.out.println("Main loop going to sleep");
            wait(); // Wait for wakeup
        } catch (InterruptedException e) {
            System.out.println("Wait Interrupted");
            break;
        }
    }
}

    public synchronized void wakeup() {
		this.has_work = true;
		notifyAll();
    }

    
}