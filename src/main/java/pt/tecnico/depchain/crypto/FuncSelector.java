package pt.tecnico.depchain.crypto;

import org.web3j.crypto.Hash;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Utility class for calculating function selectors.
 */
public class FuncSelector {

    // Static function signatures
    public static final String NAME = "name()";
    public static final String SYMBOL = "symbol()";
    public static final String DECIMALS = "decimals()";
    public static final String TOTAL_SUPPLY = "totalSupply()";
    public static final String BALANCE_OF = "balanceOf(address)";
    public static final String TRANSFER = "transfer(address,uint256)";
    public static final String APPROVE = "approve(address,uint256)";
    public static final String ALLOWANCE = "allowance(address,address)";
    public static final String TRANSFER_FROM = "transferFrom(address,address,uint256)";
    public static final String INCREASE_ALLOWANCE = "increaseAllowance(address,uint256)";
    public static final String DECREASE_ALLOWANCE = "decreaseAllowance(address,uint256)";

    //Calculates the function selector for a given function signature.
    public static String getFunctionSelector(String signature) {
        // Calculate the Keccak-256 hash of the function signature
        String hash = Hash.sha3String(signature);
        // Return the first 4 bytes of the hash
        return "0x" + hash.substring(2, 10);
    }

}