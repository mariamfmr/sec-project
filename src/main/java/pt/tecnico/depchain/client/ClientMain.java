package pt.tecnico.depchain.client;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Scanner;
import pt.tecnico.depchain.membership.Config;
import pt.tecnico.depchain.membership.Membership;

/**
 * ClientMain is the entry point for the client application.
 * It initializes the client, connects to a replica, and allows the user to send commands.
 */
public class ClientMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: ClientMain <clientId>");
            return;
        }

        String clientId = args[0];

        // Load membership and keys
        Membership.loadCsvFile(Config.getClientsCsv(), true);
        Membership.loadCsvFile(Config.getMembershipCsv(), false);
        Membership.loadKeyStore(Config.getKeysClientTruststorePath(), Config.getKeyTruststorePassword());
        Membership.loadKeyStore(Config.getKeysTruststorePath(), Config.getKeyTruststorePassword());

        PrivateKey sk = Membership.getPrivateKey(clientId);
        PublicKey pk = Membership.getPublicKey(clientId);
        if (sk == null || pk == null) throw new IllegalStateException("Missing client keys for " + clientId);

        String selfAddress = Membership.getAddress(clientId);

        // Build DH MAC keys for client-replica communication
        Membership.buildDHClientKeys(clientId, sk);

        // Initialize client and blockchain client, and start interactive menu
        try (DepChainClient depChainClient = new DepChainClient(clientId, new KeyPair(pk, sk));

             BlockchainClient blockchainClient = new BlockchainClient(selfAddress, new KeyPair(pk, sk), depChainClient);

             Scanner scanner = new Scanner(System.in)) {
            // Start listening for replies
            depChainClient.listenForReplies();

            System.out.println(
                "[Client] Client initialized. Enter commands to send to the blockchain (type 'exit' to quit):");

            while (true) {
                // Small delay to ensure menu is printed after any incoming replies
                Thread.sleep(100);

                // Print menu and read user input
                printMenu(clientId);

                System.out.print("$ Select an option: ");

                String option = scanner.nextLine().trim();

                if (option.equalsIgnoreCase("exit")) {
                    System.out.println("[Client] Exiting client...");
                    break;
                }

                try {
                    // Handle the selected menu option
                    handleMenuOption(Integer.parseInt(option), blockchainClient, scanner);

                } catch (NumberFormatException e) {
                    System.out.println("[Client] Invalid option! Please enter a number.");
                } catch (Exception e) {
                    System.err.println("[Client] Error: " + e.getMessage());
                }
            }
        }
    }

    // Prints the main menu options for the client.
    private static void printMenu(String clientId) {
        System.out.println("=================================== Depchain ===============================");
        System.out.println("[" + clientId + "]");
        System.out.println("> Transactions:");
        System.out.println("    1 - Transfer (DepCoin)");
        System.out.println("> Contracts:");
        System.out.println("    2 - ISTCoin");
        System.out.println("> Quit:");
        System.out.println("    0 - Exit");
        System.out.println("============================================================================");
    }

    // Handles the user's menu selection and executes the corresponding blockchain operations.
    private static void handleMenuOption(int option, BlockchainClient blockchainClient, Scanner scanner)
        throws Exception {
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

    // Handles the DepCoin transfer operation by prompting the user for receiver address and amount, then executing the
    // transfer.
    private static void handleDepCoinTransfer(BlockchainClient blockchainClient, Scanner scanner) throws Exception {
        System.out.print("Insert receiver address: ");
        String receiver = scanner.nextLine().trim();
        System.out.print("Insert amount to transfer: ");
        long amount = Long.parseLong(scanner.nextLine().trim());

        // Execute the transfer of DepCoin to the specified receiver and amount
        blockchainClient.executeExternal(receiver, amount);
    }

    // Handles the ISTCoin menu by displaying options related to ISTCoin operations and executing the selected operation
    // based on user input.
    private static void handleISTCoinMenu(BlockchainClient blockchainClient, Scanner scanner) {
        printISTCoinMenu();
        System.out.print("$ Select an option: ");
        int option = Integer.parseInt(scanner.nextLine().trim());

        switch (option) {
            case 1:
                // Retrieve and display the currency name of ISTCoin from the blockchain client
                System.out.println("[Client] Currency name: " + blockchainClient.name(Config.getContractAddress()));
                break;
            case 2:
                // Retrieve and display the currency symbol of ISTCoin from the blockchain client
                System.out.println("[Client] Currency symbol: " + blockchainClient.symbol(Config.getContractAddress()));
                break;
            case 3:
                // Retrieve and display the number of decimals for ISTCoin from the blockchain client
                System.out.println("[Client] Decimals: " + blockchainClient.decimals(Config.getContractAddress()));
                break;
            case 4:
                // Retrieve and display the total supply of ISTCoin from the blockchain client
                System.out.println("[Client] Total supply: " +
                                   blockchainClient.totalSupply(Config.getContractAddress()));
                break;
            case 5:
                // Prompt the user for an owner address, then retrieve and display the balance of that address for
                // ISTCoin from the blockchain client
                System.out.print("Insert owner address: ");
                String owner = scanner.nextLine().trim();
                System.out.println("[Client] Balance of " + owner + ": " +
                                   blockchainClient.balanceOf(Config.getContractAddress(), owner));
                break;
            case 6:
                // Prompt the user for a receiver address and amount, then execute a transfer of ISTCoin to the
                // specified receiver and amount using the blockchain client
                System.out.print("Insert receiver address: ");
                String receiver = scanner.nextLine().trim();
                System.out.print("Insert amount to transfer: ");
                long amount = Long.parseLong(scanner.nextLine().trim());
                blockchainClient.transfer(Config.getContractAddress(), receiver, amount);
                System.out.println("[Client] Transfer request sent.");
                break;
            case 7:
                // Prompt the user for an owner address, receiver address, and amount, then execute a transfer of
                // ISTCoin from the specified owner to the receiver with the specified amount using the blockchain
                // client
                System.out.print("Insert owner address: ");
                String from = scanner.nextLine().trim();
                System.out.print("Insert receiver address: ");
                String to = scanner.nextLine().trim();
                System.out.print("Insert amount to transfer: ");
                long value = Long.parseLong(scanner.nextLine().trim());
                blockchainClient.transferFrom(Config.getContractAddress(), from, to, value);
                System.out.println("[Client] TransferFrom request sent.");
                break;
            case 8:
                // Prompt the user for a spender address and amount, then execute an approval of ISTCoin for the
                // specified spender and amount using the blockchain client
                System.out.print("Insert spender address: ");
                String spender = scanner.nextLine().trim();
                System.out.print("Insert amount: ");
                long val = Long.parseLong(scanner.nextLine().trim());
                blockchainClient.approve(Config.getContractAddress(), spender, val);
                System.out.println("[Client] Approve request sent.");
                break;
            case 9:
                // Prompt the user for an owner address and spender address, then retrieve and display the allowance of
                // ISTCoin for the specified owner and spender from the blockchain client
                System.out.print("Insert owner address: ");
                String ownerAddress = scanner.nextLine().trim();
                System.out.print("Insert spender address: ");
                String spend = scanner.nextLine().trim();
                System.out.println("[Client] Allowance: " +
                                   blockchainClient.allowance(Config.getContractAddress(), ownerAddress, spend));
                break;
            case 10:
                // Handle the mixed transaction option for ISTCoin, allowing the user to choose a function and send a
                // DepCoin value with the contract call
                handleISTCoinMixedTx(blockchainClient, scanner);
                break;
            case 0:
                System.out.println("[Client] Returning to main menu...");
                break;
            default:
                System.out.println("[Client] Invalid option! Try again.");
        }
    }

    // Handles mixed ISTCoin transactions with DepCoin value transfer.
    private static void handleISTCoinMixedTx(BlockchainClient blockchainClient, Scanner scanner) {
        System.out.print("Contract address (leave empty for default ISTCoin): ");
        String contractAddressInput = scanner.nextLine().trim();
        String contractAddress = contractAddressInput.isEmpty() ? Config.getContractAddress() : contractAddressInput;

        System.out.print("DepCoin value to send with contract call: ");
        long depCoinValue = Long.parseLong(scanner.nextLine().trim());

        printISTCoinMixedFunctionMenu();
        System.out.print("$ Select a function: ");
        int mixedOption = Integer.parseInt(scanner.nextLine().trim());

        switch (mixedOption) {
            case 1:
                System.out.println("[Client] name: " + blockchainClient.nameWithDepCoin(contractAddress, depCoinValue));
                break;
            case 2:
                System.out.println("[Client] symbol: " +
                                   blockchainClient.symbolWithDepCoin(contractAddress, depCoinValue));
                break;
            case 3:
                System.out.println("[Client] decimals: " +
                                   blockchainClient.decimalsWithDepCoin(contractAddress, depCoinValue));
                break;
            case 4:
                System.out.println("[Client] totalSupply: " +
                                   blockchainClient.totalSupplyWithDepCoin(contractAddress, depCoinValue));
                break;
            case 5:
                System.out.print("Insert owner address: ");
                String mixedOwner = scanner.nextLine().trim();
                System.out.println("[Client] balanceOf(" + mixedOwner + "): " +
                                   blockchainClient.balanceOfWithDepCoin(contractAddress, mixedOwner, depCoinValue));
                break;
            case 6:
                System.out.print("Insert receiver address: ");
                String transferReceiver = scanner.nextLine().trim();
                System.out.print("Insert token amount to transfer: ");
                long transferAmount = Long.parseLong(scanner.nextLine().trim());
                blockchainClient.transferWithDepCoin(contractAddress, transferReceiver, transferAmount, depCoinValue);
                System.out.println("[Client] Mixed transfer request sent.");
                break;
            case 7:
                System.out.print("Insert owner address: ");
                String from = scanner.nextLine().trim();
                System.out.print("Insert receiver address: ");
                String to = scanner.nextLine().trim();
                System.out.print("Insert token amount to transfer: ");
                long transferFromAmount = Long.parseLong(scanner.nextLine().trim());
                blockchainClient.transferFromWithDepCoin(contractAddress, from, to, transferFromAmount, depCoinValue);
                System.out.println("[Client] Mixed transferFrom request sent.");
                break;
            case 8:
                System.out.print("Insert spender address: ");
                String spender = scanner.nextLine().trim();
                System.out.print("Insert token amount: ");
                long approveAmount = Long.parseLong(scanner.nextLine().trim());
                blockchainClient.approveWithDepCoin(contractAddress, spender, approveAmount, depCoinValue);
                System.out.println("[Client] Mixed approve request sent.");
                break;
            case 9:
                System.out.print("Insert owner address: ");
                String allowanceOwner = scanner.nextLine().trim();
                System.out.print("Insert spender address: ");
                String allowanceSpender = scanner.nextLine().trim();
                System.out.println("[Client] allowance: " +
                                   blockchainClient.allowanceWithDepCoin(contractAddress, allowanceOwner,
                                                                         allowanceSpender, depCoinValue));
                break;
            case 0:
                System.out.println("[Client] Returning to ISTCoin menu...");
                break;
            default:
                System.out.println("[Client] Invalid function option! Try again.");
        }
    }

    // Prints the menu for mixed ISTCoin transactions with DepCoin value transfer.
    private static void printISTCoinMixedFunctionMenu() {
        System.out.println("> -------------------- Mixed Tx (Function + DepCoin Value) -------------------- <");
        System.out.println("    1 - name()");
        System.out.println("    2 - symbol()");
        System.out.println("    3 - decimals()");
        System.out.println("    4 - totalSupply()");
        System.out.println("    5 - balanceOf(owner)");
        System.out.println("    6 - transfer(receiver, amount)");
        System.out.println("    7 - transferFrom(owner, receiver, amount)");
        System.out.println("    8 - approve(spender, amount)");
        System.out.println("    9 - allowance(owner, spender)");
        System.out.println("    0 - Return");
        System.out.println("> ---------------------------------------------------------------------------- <");
    }

    // Prints the menu options related to ISTCoin operations for the user to select from.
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
        System.out.println("    10 - Mixed Tx (choose function + send DepCoin value)");
        System.out.println("> Quit:");
        System.out.println("    0 - Return to main menu");
        System.out.println("> ---------------------------------------------------------------------------- <");
    }
}