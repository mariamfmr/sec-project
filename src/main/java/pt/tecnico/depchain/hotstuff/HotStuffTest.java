package pt.tecnico.depchain.hotstuff;

import java.util.ArrayList;
import java.util.List;

public class HotStuffTest {
    public static void main(String[] args) throws Exception {
        // Step 1: Define replica IDs and ports
        String[] replicaIds = {"replica1", "replica2", "replica3", "replica4"};
        int[] ports = {9001, 9002, 9003, 9004};

        // Step 2: Launch replicas using HotStuffReplicaLauncher
        List<Process> replicaProcesses = new ArrayList<>();
        for (int i = 0; i < replicaIds.length; i++) {
            String replicaId = replicaIds[i];
            int port = ports[i];

            // Launch each replica in a separate process
            ProcessBuilder processBuilder = new ProcessBuilder(
                "java",
                "-cp", "target/sec-project.jar",
                "pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher",
                replicaId,
                String.valueOf(port)
            );
            processBuilder.inheritIO(); // Redirect output to the console
            Process process = processBuilder.start();
            replicaProcesses.add(process);

            System.out.println("Replica " + replicaId + " started on port " + port);
        }

        // Step 3: Wait for all replicas to initialize
        Thread.sleep(2000); // Wait 2 seconds for replicas to initialize

        // Step 4: Simulate a client sending a value to the leader
        String leaderId = replicaIds[0]; // replica1 is the leader for view 0
        System.out.println("Simulating client sending value to leader " + leaderId);

        // Simulate the leader receiving a value
        HotStuffImpl leader = HotStuffReplicaLauncher.getHotStuffInstance();
        leader.preparePhase("TestValue", 5000);

        // Step 5: Wait for consensus to complete
        Thread.sleep(10000); // Wait 10 seconds for consensus to complete

        // Step 6: Stop all replicas
        for (Process process : replicaProcesses) {
            process.destroy();
        }
        System.out.println("All replicas stopped.");
    }
}