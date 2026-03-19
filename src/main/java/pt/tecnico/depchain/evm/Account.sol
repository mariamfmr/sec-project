// SPDX-License-Identifier: MIT
pragma solidity ^0.8.0;

/**
 * @title Account
 * @dev Represents an externally owned account (EOA) with balance management.
 */
contract Account {
    address public owner;
    mapping(address => uint256) private balances;

    event BalanceIncreased(address indexed account, uint256 amount);
    event BalanceDecreased(address indexed account, uint256 amount);

    constructor(address _owner, uint256 _initialBalance) {
        owner = _owner;
        balances[_owner] = _initialBalance;
    }

    // Modifier to restrict access to the owner
    modifier onlyOwner() {
        require(msg.sender == owner, "Not the account owner");
        _;
    }

    // Function to increase the account balance
    function increaseBalance(uint256 amount) public onlyOwner {
        balances[owner] += amount;
        emit BalanceIncreased(owner, amount);
    }

    // Function to decrease the account balance
    function decreaseBalance(uint256 amount) public onlyOwner {
        require(balances[owner] >= amount, "Insufficient balance");
        balances[owner] -= amount;
        emit BalanceDecreased(owner, amount);
    }

    // Function to get the balance of a specific account
    function getBalance(address account) public view returns (uint256) {
        return balances[account];
    }
}