package pt.tecnico.depchain.client;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Scanner;

import pt.tecnico.depchain.membership.Membership;

/**
 * ClientMain is the entry point for the client application.
 * It initializes the client, connects to a replica, and allows the user to send commands.
 */
public class ClientMain {
    private static final String MEMBERSHIP_PATH = "src/main/java/pt/tecnico/depchain/membership/";
    private static final String KEYS_PATH = "src/main/java/pt/tecnico/depchain/keys/";

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: ClientMain <clientId>");
            return;
        }

        String clientId = args[0];

        // Load membership and keys
        Membership.loadCsvFile(MEMBERSHIP_PATH + "clients.csv", true);
        Membership.loadCsvFile(MEMBERSHIP_PATH + "membership.csv", false);
        Membership.loadKeyStore(KEYS_PATH + "client_truststore.jks", "changeit");
        Membership.loadKeyStore(KEYS_PATH + "truststore.jks", "changeit");

        PrivateKey sk = Membership.getPrivateKey(clientId);
        PublicKey pk = Membership.getPublicKey(clientId);
        if (sk == null || pk == null) throw new IllegalStateException("Missing client keys for " + clientId);

        // Build DH MAC keys for client-replica communication
        Membership.buildDHClientKeys(clientId, sk);

        try (DepChainClient client = new DepChainClient(clientId, new KeyPair(pk, sk));
            Scanner scanner = new Scanner(System.in)) {
            client.listenForReplies();

            System.out.println("[Client] Client initialized. Enter commands to send to the blockchain (type 'exit' to quit):");

            while (true) {
                printMenu();
                System.out.print("$ Select an option: ");
                String option = scanner.nextLine().trim();

                if (option.equalsIgnoreCase("exit")) {
                    System.out.println("[Client] Exiting client...");
                    break;
                }

                try {
                    handleMenuOption(Integer.parseInt(option), client, scanner);
                } catch (NumberFormatException e) {
                    System.out.println("[Client] Invalid option! Please enter a number.");
                } catch (Exception e) {
                    System.err.println("[Client] Error: " + e.getMessage());
                }
            }
        }
    }

    private static void printMenu() {
        System.out.println("=================================== Depchain ===============================");
        System.out.println("> Transactions:");
        System.out.println("    1 - Transfer (DepCoin)");
        System.out.println("> Contracts:");
        System.out.println("    2 - ISTCoin");
        System.out.println("> Quit:");
        System.out.println("    0 - Exit");
        System.out.println("============================================================================");
    }

    private static void handleMenuOption(int option, DepChainClient client, Scanner scanner) throws Exception {
        switch (option) {
            case 1:
                handleDepCoinTransfer(client, scanner);
                break;
            case 2:
                handleISTCoinMenu(client, scanner);
                break;
            case 0:
                System.out.println("[Client] Exiting...");
                System.exit(0);
                break;
            default:
                System.out.println("[Client] Invalid option! Try again.");
        }
    }

    private static void handleDepCoinTransfer(DepChainClient client, Scanner scanner) throws Exception {
        System.out.print("Insert receiver address: ");
        String receiver = scanner.nextLine().trim();
        System.out.print("Insert amount to transfer: ");
        BigInteger amount = new BigInteger(scanner.nextLine().trim());

        String requestId = client.append("transfer " + receiver + " " + amount, 15_000);
        System.out.println("[Client] DepCoin transfer request sent. Request ID: " + requestId);
    }

    private static void handleISTCoinMenu(DepChainClient client, Scanner scanner) throws Exception {
        printISTCoinMenu();
        System.out.print("$ Select an option: ");
        int option = Integer.parseInt(scanner.nextLine().trim());

        switch (option) {
            case 1:
                System.out.println("[Client] Currency name: " + client.append("istcoin name", 15_000));
                break;
            case 2:
                System.out.println("[Client] Currency symbol: " + client.append("istcoin symbol", 15_000));
                break;
            case 3:
                System.out.println("[Client] Decimals: " + client.append("istcoin decimals", 15_000));
                break;
            case 4:
                System.out.println("[Client] Total supply: " + client.append("istcoin totalSupply", 15_000));
                break;
            case 5:
                System.out.print("Insert owner address: ");
                String owner = scanner.nextLine().trim();
                System.out.println("[Client] Balance of " + owner + ": " + client.append("istcoin balanceOf " + owner, 15_000));
                break;
            case 6:
                System.out.print("Insert receiver address: ");
                String receiver = scanner.nextLine().trim();
                System.out.print("Insert amount to transfer: ");
                BigInteger amount = new BigInteger(scanner.nextLine().trim());
                System.out.println("[Client] Transfer request: " + client.append("istcoin transfer " + receiver + " " + amount, 15_000));
                break;
            case 7:
                System.out.print("Insert owner address: ");
                String from = scanner.nextLine().trim();
                System.out.print("Insert receiver address: ");
                String to = scanner.nextLine().trim();
                System.out.print("Insert amount to transfer: ");
                BigInteger value = new BigInteger(scanner.nextLine().trim());
                System.out.println("[Client] TransferFrom request: " + client.append("istcoin transferFrom " + from + " " + to + " " + value, 15_000));
                break;
            case 8:
                System.out.print("Insert spender address: ");
                String spender = scanner.nextLine().trim();
                System.out.print("Insert amount: ");
                BigInteger val = new BigInteger(scanner.nextLine().trim());
                System.out.println("[Client] Approve request: " + client.append("istcoin approve " + spender + " " + val, 15_000));
                break;
            case 9:
                System.out.print("Insert owner address: ");
                String ownerAddress = scanner.nextLine().trim();
                System.out.print("Insert spender address: ");
                String spend = scanner.nextLine().trim();
                System.out.println("[Client] Allowance request: " + client.append("istcoin allowance " + ownerAddress + " " + spend, 15_000));
                break;
            case 0:
                System.out.println("[Client] Returning to main menu...");
                break;
            default:
                System.out.println("[Client] Invalid option! Try again.");
        }
    }

    private static void printISTCoinMenu() {
        System.out.println("> ----------------------------- ISTCoin Functions ----------------------------- <");
        System.out.println("> ISTCoin:");
        System.out.println("    1 - Currency name");
        System.out.println("    2 - Currency symbol");
        System.out.println("    3 - Decimals");
        System.out.println("    4 - Total supply");
        System.out.println("    5 - Balance of <owner>");
        System.out.println("    6 - Transfer <receiver> <amount>");
        System.out.println("    7 - Transfer from <owner> <receiver> <amount>");
        System.out.println("    8 - Approve <spender> <amount>");
        System.out.println("    9 - Allowance <owner> <spender>");
        System.out.println("> Quit:");
        System.out.println("    0 - Return to main menu");
        System.out.println("> ---------------------------------------------------------------------------- <");
    }
}