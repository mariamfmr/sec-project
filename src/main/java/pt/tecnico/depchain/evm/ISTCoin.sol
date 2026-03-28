// SPDX-License-Identifier: MIT
pragma solidity ^0.8.0;

/**
 * @title ISTCoin
 * @dev ERC-20 token implementation with frontrunning-resistant approval mechanism.
 *      solc --abi --bin --optimize --overwrite -o build src/main/java/pt/tecnico/depchain/evm/ISTCoin.sol
 */
contract ISTCoin {
    string public name = "IST Coin";
    string public symbol = "IST";
    uint8 public decimals = 2;
    uint256 public totalSupply = 100_000_000 * 10 ** uint256(decimals);

    mapping(address => uint256) private balances;
    mapping(address => mapping(address => uint256)) private allowances;


    event Transfer(address indexed from, address indexed to, uint256 value);
    event Approval(address indexed owner, address indexed spender, uint256 value);

    constructor() {
        balances[msg.sender] = totalSupply; // Assign all tokens to the contract deployer
        emit Transfer(address(0), msg.sender, totalSupply);
    }

    // Returns the balance of a specific account.
    function balanceOf(address account) public view returns (uint256) {
        return balances[account];
    }

    // Transfers tokens from the sender to the recipient.
    function transfer(address to, uint256 amount) public payable returns (bool) {
        require(to != address(0), "Invalid address");
        require(balances[msg.sender] >= amount, "Insufficient balance");

        balances[msg.sender] -= amount;
        balances[to] += amount;
        emit Transfer(msg.sender, to, amount);
        return true;
    }

    // Approves a spender to spend a specific amount of tokens on behalf of the sender.
    function approve(address spender, uint256 amount) public payable returns (bool) {
        require(spender != address(0), "Invalid address");

        // Frontrunning-resistant approval
        // Zero-Check before approval
        require(allowances[msg.sender][spender] == 0 || amount == 0, "Reset allowance to zero first");

        allowances[msg.sender][spender] = amount;
        emit Approval(msg.sender, spender, amount);
        return true;
    }

    // Increases the allowance for a spender by a specific amount.
    function increaseAllowance(address spender, uint256 addedValue) public payable returns (bool) {
        require(spender != address(0), "Invalid address");

        allowances[msg.sender][spender] += addedValue;
        emit Approval(msg.sender, spender, allowances[msg.sender][spender]);
        return true;
    }

    // Decreases the allowance for a spender by a specific amount.
    function decreaseAllowance(address spender, uint256 subtractedValue) public payable returns (bool) {
        require(spender != address(0), "Invalid address");
        require(allowances[msg.sender][spender] >= subtractedValue, "Decreased allowance below zero");

        allowances[msg.sender][spender] -= subtractedValue;
        emit Approval(msg.sender, spender, allowances[msg.sender][spender]);
        return true;
    }

    // Transfers tokens on behalf of another account, using the allowance mechanism.
    function transferFrom(address from, address to, uint256 amount) public payable returns (bool) {
        require(to != address(0), "Invalid address");
        require(balances[from] >= amount, "Insufficient balance");
        require(allowances[from][msg.sender] >= amount, "Allowance exceeded");

        balances[from] -= amount;
        balances[to] += amount;
        allowances[from][msg.sender] -= amount;
        emit Transfer(from, to, amount);
        return true;
    }

    // Returns the current allowance for a spender on behalf of an owner.
    function allowance(address owner, address spender) public view returns (uint256) {
        return allowances[owner][spender];
    }

    // Accept native value transfers without calldata.
    receive() external payable {}

    // Accept native value transfers with arbitrary calldata.
    fallback() external payable {}
}