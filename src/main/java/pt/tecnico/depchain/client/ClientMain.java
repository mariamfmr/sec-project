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
    private static final String CONTRACT_ADDRESS = "0xd8b934580fcE35a11B58C6D73aDeE468a2833fa8";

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

        String selfAddress = Membership.getAddress(clientId);

        // Build DH MAC keys for client-replica communication
        Membership.buildDHClientKeys(clientId, sk);

        try (DepChainClient depChainClient = new DepChainClient(clientId, new KeyPair(pk, sk));
            BlockchainClient blockchainClient = new BlockchainClient(selfAddress, new KeyPair(pk, sk), depChainClient);
            Scanner scanner = new Scanner(System.in)) {

            depChainClient.listenForReplies();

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
                    handleMenuOption(Integer.parseInt(option), blockchainClient, scanner);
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

    private static void handleMenuOption(int option, BlockchainClient blockchainClient, Scanner scanner) throws Exception {
        switch (option) {
            case 1:
                handleDepCoinTransfer(blockchainClient, scanner);
                break;
            case 2:
                handleISTCoinMenu(blockchainClient, scanner);
                break;
            case 0:
                System.out.println("[Client] Exiting...");
                System.exit(0);
                break;
            default:
                System.out.println("[Client] Invalid option! Try again.");
        }
    }

    private static void handleDepCoinTransfer(BlockchainClient blockchainClient, Scanner scanner) throws Exception {
        System.out.print("Insert receiver address: ");
        String receiver = scanner.nextLine().trim();
        System.out.print("Insert amount to transfer: ");
        BigInteger amount = new BigInteger(scanner.nextLine().trim());
        blockchainClient.executeExternal(receiver, amount);
    }

    private static void handleISTCoinMenu(BlockchainClient blockchainClient, Scanner scanner) {
        printISTCoinMenu();
        System.out.print("$ Select an option: ");
        int option = Integer.parseInt(scanner.nextLine().trim());

        switch (option) {
            case 1:
                System.out.println("[Client] Currency name: " + blockchainClient.name(CONTRACT_ADDRESS));
                break;
            case 2:
                System.out.println("[Client] Currency symbol: " + blockchainClient.symbol(CONTRACT_ADDRESS));
                break;
            case 3:
                System.out.println("[Client] Decimals: " + blockchainClient.decimals(CONTRACT_ADDRESS));
                break;
            case 4:
                System.out.println("[Client] Total supply: " + blockchainClient.totalSupply(CONTRACT_ADDRESS));
                break;
            case 5:
                System.out.print("Insert owner address: ");
                String owner = scanner.nextLine().trim();
                System.out.println("[Client] Balance of " + owner + ": " + blockchainClient.balanceOf(CONTRACT_ADDRESS, owner));
                break;
            case 6:
                System.out.print("Insert receiver address: ");
                String receiver = scanner.nextLine().trim();
                System.out.print("Insert amount to transfer: ");
                BigInteger amount = new BigInteger(scanner.nextLine().trim());
                blockchainClient.transfer(CONTRACT_ADDRESS, receiver, amount);
                System.out.println("[Client] Transfer request sent.");
                break;
            case 7:
                System.out.print("Insert owner address: ");
                String from = scanner.nextLine().trim();
                System.out.print("Insert receiver address: ");
                String to = scanner.nextLine().trim();
                System.out.print("Insert amount to transfer: ");
                BigInteger value = new BigInteger(scanner.nextLine().trim());
                blockchainClient.transferFrom(CONTRACT_ADDRESS, from, to, value);
                System.out.println("[Client] TransferFrom request sent.");
                break;
            case 8:
                System.out.print("Insert spender address: ");
                String spender = scanner.nextLine().trim();
                System.out.print("Insert amount: ");
                BigInteger val = new BigInteger(scanner.nextLine().trim());
                blockchainClient.approve(CONTRACT_ADDRESS, spender, val);
                System.out.println("[Client] Approve request sent.");
                break;
            case 9:
                System.out.print("Insert owner address: ");
                String ownerAddress = scanner.nextLine().trim();
                System.out.print("Insert spender address: ");
                String spend = scanner.nextLine().trim();
                System.out.println("[Client] Allowance: " + blockchainClient.allowance(CONTRACT_ADDRESS, ownerAddress, spend));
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