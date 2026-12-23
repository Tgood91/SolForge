package com.example.data

object DefaultContracts {
    val starterFiles: List<ContractFileEntity> = listOf(
        ContractFileEntity(
            fileName = "Counter.sol",
            isTestFile = false,
            sourceCode = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract Counter {
    uint256 public count;
    address public owner;
    bool public paused;

    event CountChanged(address indexed actor, uint256 newCount);
    event PausedStateChanged(bool isPaused);

    modifier onlyOwner() {
        require(msg.sender == owner, "Counter: caller is not owner");
        _;
    }

    modifier whenNotPaused() {
        require(!paused, "Counter: contract is paused");
        _;
    }

    constructor(uint256 initialCount) {
        owner = msg.sender;
        count = initialCount;
        paused = false;
    }

    function increment() external whenNotPaused returns (uint256) {
        count += 1;
        emit CountChanged(msg.sender, count);
        return count;
    }

    function incrementBy(uint256 delta) external whenNotPaused returns (uint256) {
        require(delta > 0, "Counter: delta must be positive");
        count += delta;
        emit CountChanged(msg.sender, count);
        return count;
    }

    function decrement() external whenNotPaused returns (uint256) {
        require(count > 0, "Counter: underflow guard");
        count -= 1;
        emit CountChanged(msg.sender, count);
        return count;
    }

    function reset() external onlyOwner {
        count = 0;
        emit CountChanged(msg.sender, 0);
    }

    function setPaused(bool _paused) external onlyOwner {
        paused = _paused;
        emit PausedStateChanged(_paused);
    }

    function getCount() external view returns (uint256) {
        return count;
    }
}
            """.trimIndent()
        ),
        ContractFileEntity(
            fileName = "EscrowVault.sol",
            isTestFile = false,
            sourceCode = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract EscrowVault {
    enum State { Created, Funded, Released, Refunded }

    address public depositor;
    address public beneficiary;
    address public arbiter;
    uint256 public lockedAmount;
    uint256 public unlockTimestamp;
    State public currentState;

    event Funded(address indexed from, uint256 amount, uint256 unlockTime);
    event Released(address indexed to, uint256 amount);
    event Refunded(address indexed to, uint256 amount);

    modifier onlyArbiter() {
        require(msg.sender == arbiter, "Escrow: only arbiter");
        _;
    }

    constructor(address _beneficiary, address _arbiter, uint256 _lockSeconds) {
        depositor = msg.sender;
        beneficiary = _beneficiary;
        arbiter = _arbiter;
        unlockTimestamp = block.timestamp + _lockSeconds;
        currentState = State.Created;
    }

    function fund() external payable {
        require(msg.sender == depositor, "Escrow: only depositor");
        require(currentState == State.Created, "Escrow: already funded");
        require(msg.value > 0, "Escrow: zero deposit");
        lockedAmount = msg.value;
        currentState = State.Funded;
        emit Funded(msg.sender, msg.value, unlockTimestamp);
    }

    function release() external onlyArbiter {
        require(currentState == State.Funded, "Escrow: not funded");
        require(block.timestamp >= unlockTimestamp, "Escrow: timelock active");
        uint256 payout = lockedAmount;
        lockedAmount = 0;
        currentState = State.Released;
        beneficiary.transfer(payout);
        emit Released(beneficiary, payout);
    }

    function refund() external onlyArbiter {
        require(currentState == State.Funded, "Escrow: not funded");
        uint256 payout = lockedAmount;
        lockedAmount = 0;
        currentState = State.Refunded;
        depositor.transfer(payout);
        emit Refunded(depositor, payout);
    }

    function getStatus() external view returns (uint256) {
        return lockedAmount;
    }
}
            """.trimIndent()
        ),
        ContractFileEntity(
            fileName = "GovernanceRegistry.sol",
            isTestFile = false,
            sourceCode = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract GovernanceRegistry {
    address public admin;
    uint256 public proposalCount;
    mapping(uint256 => uint256) public yesVotes;
    mapping(uint256 => uint256) public noVotes;
    mapping(address => mapping(uint256 => bool)) public hasVoted;

    event ProposalCreated(uint256 indexed proposalId, address indexed creator);
    event VoteCast(address indexed voter, uint256 indexed proposalId, bool support);

    constructor() {
        admin = msg.sender;
        proposalCount = 0;
    }

    function createProposal() external returns (uint256) {
        proposalCount += 1;
        emit ProposalCreated(proposalCount, msg.sender);
        return proposalCount;
    }

    function castVote(uint256 proposalId, bool support) external {
        require(proposalId > 0 && proposalId <= proposalCount, "Gov: invalid proposal");
        require(!hasVoted[msg.sender][proposalId], "Gov: already voted");
        hasVoted[msg.sender][proposalId] = true;
        if (support) {
            yesVotes[proposalId] += 1;
        } else {
            noVotes[proposalId] += 1;
        }
        emit VoteCast(msg.sender, proposalId, support);
    }

    function getTally(uint256 proposalId) external view returns (uint256) {
        return yesVotes[proposalId];
    }
}
            """.trimIndent()
        ),
        ContractFileEntity(
            fileName = "CounterTest.sol",
            isTestFile = true,
            sourceCode = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract CounterTest {
    address public counter;

    function setUp() public {
        counter = new Counter(10);
    }

    function testInitialValue() public {
        uint256 val = counter.getCount();
        assertEq(val, 10);
    }

    function testIncrement() public {
        counter.increment();
        assertEq(counter.getCount(), 11);
    }

    function testIncrementByDelta() public {
        counter.incrementBy(25);
        assertEq(counter.getCount(), 35);
    }

    function testDecrementAndReset() public {
        counter.decrement();
        assertEq(counter.getCount(), 9);
        counter.reset();
        assertEq(counter.getCount(), 0);
    }

    function testFailDecrementBelowZero() public {
        counter.reset();
        counter.decrement();
    }
}
            """.trimIndent()
        ),
        ContractFileEntity(
            fileName = "SoladyVault.sol",
            isTestFile = false,
            sourceCode = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";
import "solady/utils/ReentrancyGuardTransient.sol";
import "@openzeppelin/contracts/utils/Pausable.sol";

/// @title SoladyVault — Hybrid Solady + OpenZeppelin v5 contract
contract SoladyVault is Ownable, ReentrancyGuardTransient, Pausable {
    uint256 public totalDeposits;
    mapping(address => uint256) public deposits;

    event Deposited(address indexed account, uint256 amount);
    event Withdrawn(address indexed account, uint256 amount);

    constructor(uint256 initialReserve) {
        _initializeOwner(msg.sender);
        totalDeposits = initialReserve;
    }

    function deposit(uint256 amount) external whenNotPaused nonReentrant returns (uint256) {
        require(amount > 0, "Vault: zero amount");
        deposits[msg.sender] += amount;
        totalDeposits += amount;
        emit Deposited(msg.sender, amount);
        return deposits[msg.sender];
    }

    function withdraw(uint256 amount) external whenNotPaused nonReentrant returns (uint256) {
        require(deposits[msg.sender] >= amount, "Vault: insufficient deposit");
        deposits[msg.sender] -= amount;
        totalDeposits -= amount;
        emit Withdrawn(msg.sender, amount);
        return deposits[msg.sender];
    }

    function pause() external onlyOwner {
        _pause();
    }

    function unpause() external onlyOwner {
        _unpause();
    }
}
            """.trimIndent()
        )
    )
}
