const { Web3 } = require('web3');
const web3 = new Web3(); // No provider needed for this use case

// Function to calculate the selector
function getFunctionSelector(signature) {
    const hash = web3.utils.keccak256(signature); // Keccak-256 hash of the function signature
    return hash.substring(0, 10); // First 4 bytes (8 hex characters) of the hash
}

// Function signatures from ISTCoin.sol
const signatures = [
    "name()",
    "symbol()",
    "decimals()",
    "totalSupply()",
    "balanceOf(address)",
    "transfer(address,uint256)",
    "approve(address,uint256)",
    "allowance(address,address)",
    "transferFrom(address,address,uint256)",
    "increaseAllowance(address,uint256)",
    "decreaseAllowance(address,uint256)"
];

// Calculate and print the selectors
signatures.forEach(signature => {
    console.log(`Function: ${signature}`);
    console.log(`Selector: ${getFunctionSelector(signature)}`);
    console.log('---');
});

/*
---
Function: name()
Selector: 0x06fdde03
---
Function: symbol()
Selector: 0x95d89b41
---
Function: decimals()
Selector: 0x313ce567
---
Function: totalSupply()
Selector: 0x18160ddd
---
Function: balanceOf(address)
Selector: 0x70a08231
---
Function: transfer(address,uint256)
Selector: 0xa9059cbb
---
Function: approve(address,uint256)
Selector: 0x095ea7b3
---
Function: allowance(address,address)
Selector: 0xdd62ed3e
---
Function: transferFrom(address,address,uint256)
Selector: 0x23b872dd
---
Function: increaseAllowance(address,uint256)
Selector: 0x39509351
---
Function: decreaseAllowance(address,uint256)
Selector: 0xa457c2d7
---
*/