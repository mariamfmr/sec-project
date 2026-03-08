package pt.tecnico.depchain.hotstuff;

import java.util.ArrayList;
import java.util.List;

public class HotStuffTest {
    public static void main(String[] args) throws Exception {
        // Step 1: Define node IDs and ports
        String[] nodeIds = {"node1", "node2", "node3", "node4"};
        int[] ports = {9001, 9002, 9003, 9004};

        // Step 2: Launch nodes using HotStuffNodeLauncher
        List<Process> nodeProcesses = new ArrayList<>();
        for (int i = 0; i < nodeIds.length; i++) {
            String nodeId = nodeIds[i];
            int port = ports[i];

            // Launch each node in a separate process
            ProcessBuilder processBuilder = new ProcessBuilder(
                "java",
                "-cp", "target/sec-project.jar",
                "pt.tecnico.depchain.hotstuff.HotStuffNodeLauncher",
                nodeId,
                String.valueOf(port)
            );
            processBuilder.inheritIO(); // Redirect output to the console
            Process process = processBuilder.start();
            nodeProcesses.add(process);

            System.out.println("Node " + nodeId + " started on port " + port);
        }

        // Step 3: Wait for all nodes to initialize
        Thread.sleep(2000); // Wait 2 seconds for nodes to initialize

        // Step 4: Simulate a client sending a value to the leader
        String leaderId = nodeIds[0]; // node1 is the leader for view 0
        System.out.println("Simulating client sending value to leader " + leaderId);

        // Simulate the leader receiving a value
        HotStuffImpl leader = HotStuffNodeLauncher.getHotStuffInstance();
        leader.preparePhase("TestValue", 5000);

        // Step 5: Wait for consensus to complete
        Thread.sleep(10000); // Wait 10 seconds for consensus to complete

        // Step 6: Stop all nodes
        for (Process process : nodeProcesses) {
            process.destroy();
        }
        System.out.println("All nodes stopped.");
    }
}