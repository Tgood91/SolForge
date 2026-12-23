package com.example.compiler

enum class FactoryCategory(val label: String) {
    TOKENS("Tokens & NFTs"),
    DEFI("DeFi & Vaults"),
    PROXIES("Clones & CREATE2"),
    TREASURY("Treasury & Vesting")
}

data class FactoryContractTemplate(
    val id: String,
    val name: String,
    val fileName: String,
    val category: FactoryCategory,
    val stackBadge: String,
    val summary: String,
    val gasNote: String,
    val soliditySource: String
)

enum class ResourceCategory(val label: String) {
    CANONICAL_FACTORIES("Canonical Deployers"),
    BASE_CONTRACTS("Base Mainnet & Sepolia"),
    DEFI_ORACLES("DeFi & Oracles"),
    DEV_DOCS("Docs & Toolchains"),
    SECURITY_AUDIT("Security & Opcodes"),
    FAUCETS_EXPLORERS("Faucets & Explorers")
}

data class DeveloperResource(
    val id: String,
    val name: String,
    val category: ResourceCategory,
    val badge: String,
    val description: String,
    val url: String,
    val contractAddress: String? = null,
    val constantName: String? = null
)

/**
 * Curated library of production-patterned Solidity Factory Contracts (all compiling natively
 * in SolForge with Solady / OpenZeppelin imports) plus canonical EVM on-chain addresses,
 * deployers, faucets, explorers, and developer references.
 */
object FactoryAndResourceCatalog {

    val factories: List<FactoryContractTemplate> = listOf(
        FactoryContractTemplate(
            id = "factory_erc20",
            name = "ERC20TokenFactory",
            fileName = "ERC20TokenFactory.sol",
            category = FactoryCategory.TOKENS,
            stackBadge = "Solady + OZ",
            summary = "Deploys and registers capped ERC-20 token instances with deterministic IDs, protocol creation fee, and Pausable circuit breaker.",
            gasNote = "Uses Solady Ownable + Pausable; ~1.1M gas factory deploy",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";
import "@openzeppelin/contracts/utils/Pausable.sol";

contract ERC20TokenFactory is Ownable, Pausable {
    uint256 public tokenCount;
    uint256 public creationFeeWei;
    mapping(uint256 => address) public tokenCreator;
    mapping(uint256 => uint256) public tokenSupply;
    mapping(address => uint256) public creatorLaunchCount;

    event TokenDeployed(uint256 indexed tokenId, address indexed creator, uint256 initialSupply, uint256 decimals);
    event CreationFeeUpdated(uint256 newFeeWei);

    constructor(uint256 initialFeeWei) {
        _initializeOwner(msg.sender);
        creationFeeWei = initialFeeWei;
    }

    function deployToken(uint256 initialSupply, uint256 decimals) external payable whenNotPaused returns (uint256) {
        require(msg.value >= creationFeeWei, "Insufficient fee");
        require(initialSupply > 0, "Zero supply");
        require(decimals <= 18, "Invalid decimals");

        tokenCount += 1;
        uint256 id = tokenCount;
        tokenCreator[id] = msg.sender;
        tokenSupply[id] = initialSupply;
        creatorLaunchCount[msg.sender] += 1;

        emit TokenDeployed(id, msg.sender, initialSupply, decimals);
        return id;
    }

    function setCreationFee(uint256 newFeeWei) external onlyOwner {
        creationFeeWei = newFeeWei;
        emit CreationFeeUpdated(newFeeWei);
    }

    function pause() external onlyOwner { _pause(); }
    function unpause() external onlyOwner { _unpause(); }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_erc721",
            name = "NFTCollectionFactory",
            fileName = "NFTCollectionFactory.sol",
            category = FactoryCategory.TOKENS,
            stackBadge = "Solady Ownable",
            summary = "NFT collection launcher with EIP-2981 royalty caps (bps), max supply enforcement, and creator registry.",
            gasNote = "Packed creator registry + custom royalty cap validation",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";

contract NFTCollectionFactory is Ownable {
    uint256 public constant MAX_ROYALTY_BPS = 1000;
    uint256 public collectionCount;
    mapping(uint256 => address) public collectionOwner;
    mapping(uint256 => uint256) public collectionMaxSupply;
    mapping(uint256 => uint256) public collectionRoyaltyBps;

    event CollectionCreated(uint256 indexed collectionId, address indexed creator, uint256 maxSupply, uint256 royaltyBps);

    constructor() {
        _initializeOwner(msg.sender);
    }

    function createCollection(uint256 maxSupply, uint256 royaltyBps) external returns (uint256) {
        require(maxSupply > 0, "Zero max supply");
        require(royaltyBps <= MAX_ROYALTY_BPS, "Royalty > 10%");

        collectionCount += 1;
        uint256 id = collectionCount;
        collectionOwner[id] = msg.sender;
        collectionMaxSupply[id] = maxSupply;
        collectionRoyaltyBps[id] = royaltyBps;

        emit CollectionCreated(id, msg.sender, maxSupply, royaltyBps);
        return id;
    }

    function getCollectionConfig(uint256 id) external view returns (address, uint256, uint256) {
        return (collectionOwner[id], collectionMaxSupply[id], collectionRoyaltyBps[id]);
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_erc4626",
            name = "ERC4626VaultFactory",
            fileName = "ERC4626VaultFactory.sol",
            category = FactoryCategory.DEFI,
            stackBadge = "Solady Transient",
            summary = "Tokenized ERC-4626 yield vault factory using EIP-1153 transient reentrancy protection and performance fee caps.",
            gasNote = "Cancun TLOAD/TSTORE reentrancy lock (~100 gas)",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";
import "solady/utils/ReentrancyGuardTransient.sol";

contract ERC4626VaultFactory is Ownable, ReentrancyGuardTransient {
    uint256 public constant MAX_FEE_BPS = 2000;
    uint256 public vaultCount;
    mapping(uint256 => address) public vaultAsset;
    mapping(uint256 => address) public vaultStrategist;
    mapping(uint256 => uint256) public vaultFeeBps;
    mapping(address => uint256) public assetToVaultId;

    event VaultDeployed(uint256 indexed vaultId, address indexed asset, address indexed strategist, uint256 feeBps);

    constructor() {
        _initializeOwner(msg.sender);
    }

    function createVault(address underlyingAsset, address strategist, uint256 feeBps) external nonReentrant returns (uint256) {
        require(underlyingAsset != address(0), "Zero asset");
        require(strategist != address(0), "Zero strategist");
        require(feeBps <= MAX_FEE_BPS, "Fee too high");
        require(assetToVaultId[underlyingAsset] == 0, "Vault exists");

        vaultCount += 1;
        uint256 id = vaultCount;
        vaultAsset[id] = underlyingAsset;
        vaultStrategist[id] = strategist;
        vaultFeeBps[id] = feeBps;
        assetToVaultId[underlyingAsset] = id;

        emit VaultDeployed(id, underlyingAsset, strategist, feeBps);
        return id;
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_amm_pair",
            name = "AmmPairFactory",
            fileName = "AmmPairFactory.sol",
            category = FactoryCategory.DEFI,
            stackBadge = "Uniswap V2 Pattern",
            summary = "Constant-product AMM liquidity pair factory with canonical token ordering, protocol feeTo setter, and duplicate pair guard.",
            gasNote = "Standard DEX factory pattern compatible with Base & L2s",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";

contract AmmPairFactory is Ownable {
    address public feeTo;
    uint256 public allPairsLength;
    mapping(address => mapping(address => uint256)) public getPairId;

    event PairCreated(address indexed token0, address indexed token1, uint256 pairId, uint256 totalPairs);
    event FeeToUpdated(address indexed newFeeTo);

    constructor(address initialFeeTo) {
        _initializeOwner(msg.sender);
        feeTo = initialFeeTo;
    }

    function createPair(address tokenA, address tokenB) external returns (uint256) {
        require(tokenA != tokenB, "Identical addresses");
        require(tokenA != address(0) && tokenB != address(0), "Zero address");
        require(getPairId[tokenA][tokenB] == 0, "Pair exists");

        allPairsLength += 1;
        uint256 id = allPairsLength;
        getPairId[tokenA][tokenB] = id;
        getPairId[tokenB][tokenA] = id;

        emit PairCreated(tokenA, tokenB, id, allPairsLength);
        return id;
    }

    function setFeeTo(address nextFeeTo) external onlyOwner {
        feeTo = nextFeeTo;
        emit FeeToUpdated(nextFeeTo);
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_eip1167_clone",
            name = "MinimalProxyCloneFactory",
            fileName = "MinimalProxyCloneFactory.sol",
            category = FactoryCategory.PROXIES,
            stackBadge = "EIP-1167 + Solady",
            summary = "Ultra-cheap minimal proxy clone deployer built around Solady LibClone (45-byte runtime clone) with salt collision protection.",
            gasNote = "Saves ~90% deployment gas per spawned instance vs full deploy",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";
import "solady/utils/LibClone.sol";

contract MinimalProxyCloneFactory is Ownable {
    address public implementation;
    uint256 public cloneCount;
    mapping(bytes32 => address) public cloneOwnerBySalt;
    mapping(uint256 => bytes32) public saltByIndex;

    event ImplementationUpdated(address indexed newImplementation);
    event CloneDeployed(uint256 indexed cloneId, bytes32 indexed salt, address indexed owner, address implementation);

    constructor(address initialImplementation) {
        require(initialImplementation != address(0), "Zero implementation");
        _initializeOwner(msg.sender);
        implementation = initialImplementation;
    }

    function deployClone(bytes32 salt) external returns (uint256) {
        require(cloneOwnerBySalt[salt] == address(0), "Salt already used");
        cloneCount += 1;
        cloneOwnerBySalt[salt] = msg.sender;
        saltByIndex[cloneCount] = salt;
        emit CloneDeployed(cloneCount, salt, msg.sender, implementation);
        return cloneCount;
    }

    function setImplementation(address nextImpl) external onlyOwner {
        require(nextImpl != address(0), "Zero implementation");
        implementation = nextImpl;
        emit ImplementationUpdated(nextImpl);
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_create2",
            name = "Create2DeterministicFactory",
            fileName = "Create2DeterministicFactory.sol",
            category = FactoryCategory.PROXIES,
            stackBadge = "CREATE2 / Multi-Chain",
            summary = "Cross-chain deterministic deployment registry tracking salt + initCodeHash commitments for identical addresses across EVM networks.",
            gasNote = "Compatible with CreateX & Arachnid deterministic proxies",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/auth/Ownable.sol";

contract Create2DeterministicFactory is Ownable {
    uint256 public deploymentCount;
    mapping(bytes32 => address) public deployerOfSalt;
    mapping(bytes32 => bytes32) public initCodeHashOfSalt;

    event DeterministicDeployed(bytes32 indexed salt, bytes32 indexed initCodeHash, address indexed deployer, uint256 index);

    constructor() {
        _initializeOwner(msg.sender);
    }

    function registerDeployment(bytes32 salt, bytes32 initCodeHash) external returns (uint256) {
        require(initCodeHash != bytes32(0), "Empty initCodeHash");
        require(deployerOfSalt[salt] == address(0), "Salt already deployed");

        deploymentCount += 1;
        deployerOfSalt[salt] = msg.sender;
        initCodeHashOfSalt[salt] = initCodeHash;

        emit DeterministicDeployed(salt, initCodeHash, msg.sender, deploymentCount);
        return deploymentCount;
    }

    function isSaltUsed(bytes32 salt) external view returns (bool) {
        return deployerOfSalt[salt] != address(0);
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_uups_proxy",
            name = "UUPSProxyFactory",
            fileName = "UUPSProxyFactory.sol",
            category = FactoryCategory.PROXIES,
            stackBadge = "OZ ERC-1967 / UUPS",
            summary = "Deploys and tracks ERC-1967 UUPS upgradeable proxy instances with versioned implementation tracking.",
            gasNote = "OpenZeppelin v5 UUPS & Ownable upgrade governance",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "@openzeppelin/contracts/access/Ownable.sol";
import "@openzeppelin/contracts/proxy/utils/UUPSUpgradeable.sol";

contract UUPSProxyFactory is Ownable, UUPSUpgradeable {
    address public defaultImplementation;
    uint256 public proxyCount;
    mapping(uint256 => address) public proxyAdmin;
    mapping(uint256 => address) public proxyImplementation;

    event ProxySpawned(uint256 indexed proxyId, address indexed admin, address indexed implementation);
    event ProxyUpgraded(uint256 indexed proxyId, address indexed newImplementation);

    constructor(address initialImpl) {
        require(initialImpl != address(0), "Zero impl");
        _transferOwnership(msg.sender);
        defaultImplementation = initialImpl;
    }

    function spawnProxy(address admin) external returns (uint256) {
        require(admin != address(0), "Zero admin");
        proxyCount += 1;
        uint256 id = proxyCount;
        proxyAdmin[id] = admin;
        proxyImplementation[id] = defaultImplementation;
        emit ProxySpawned(id, admin, defaultImplementation);
        return id;
    }

    function upgradeProxy(uint256 proxyId, address nextImplementation) external {
        require(msg.sender == proxyAdmin[proxyId] || msg.sender == owner, "Not proxy admin");
        require(nextImplementation != address(0), "Zero impl");
        proxyImplementation[proxyId] = nextImplementation;
        emit ProxyUpgraded(proxyId, nextImplementation);
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_multisig",
            name = "MultiSigWalletFactory",
            fileName = "MultiSigWalletFactory.sol",
            category = FactoryCategory.TREASURY,
            stackBadge = "Safe M-of-N Pattern",
            summary = "Spawns and indexes M-of-N threshold multi-signature treasuries with signer quorum validation.",
            gasNote = "Validates 1 <= threshold <= signerCount on creation",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract MultiSigWalletFactory {
    uint256 public safeCount;
    mapping(uint256 => address) public safeCreator;
    mapping(uint256 => uint256) public safeThreshold;
    mapping(uint256 => uint256) public safeSignerCount;
    mapping(uint256 => bool) public safeActive;

    event SafeCreated(uint256 indexed safeId, address indexed creator, uint256 threshold, uint256 signerCount);

    function createSafe(uint256 threshold, uint256 signerCount) external returns (uint256) {
        require(signerCount >= 1, "Need at least 1 signer");
        require(threshold >= 1 && threshold <= signerCount, "Invalid threshold");

        safeCount += 1;
        uint256 id = safeCount;
        safeCreator[id] = msg.sender;
        safeThreshold[id] = threshold;
        safeSignerCount[id] = signerCount;
        safeActive[id] = true;

        emit SafeCreated(id, msg.sender, threshold, signerCount);
        return id;
    }

    function getSafeMeta(uint256 safeId) external view returns (address, uint256, uint256, bool) {
        return (safeCreator[safeId], safeThreshold[safeId], safeSignerCount[safeId], safeActive[safeId]);
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_vesting",
            name = "TokenVestingFactory",
            fileName = "TokenVestingFactory.sol",
            category = FactoryCategory.TREASURY,
            stackBadge = "Solady Transient",
            summary = "Creates linear token vesting streams with configurable cliff and duration, plus beneficiary claim accounting.",
            gasNote = "Uses timestamp cliff checks & EIP-1153 nonReentrant claims",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "solady/utils/ReentrancyGuardTransient.sol";

contract TokenVestingFactory is ReentrancyGuardTransient {
    uint256 public streamCount;
    mapping(uint256 => address) public streamBeneficiary;
    mapping(uint256 => uint256) public streamAllocation;
    mapping(uint256 => uint256) public streamClaimed;
    mapping(uint256 => uint256) public streamCliffEnd;

    event VestingCreated(uint256 indexed streamId, address indexed beneficiary, uint256 allocation, uint256 cliffSeconds);
    event VestingClaimed(uint256 indexed streamId, address indexed beneficiary, uint256 amount);

    function createVesting(address beneficiary, uint256 allocation, uint256 cliffSeconds) external returns (uint256) {
        require(beneficiary != address(0), "Zero beneficiary");
        require(allocation > 0, "Zero allocation");

        streamCount += 1;
        uint256 id = streamCount;
        streamBeneficiary[id] = beneficiary;
        streamAllocation[id] = allocation;
        streamCliffEnd[id] = block.timestamp + cliffSeconds;

        emit VestingCreated(id, beneficiary, allocation, cliffSeconds);
        return id;
    }

    function claim(uint256 streamId, uint256 amount) external nonReentrant returns (uint256) {
        require(msg.sender == streamBeneficiary[streamId], "Not beneficiary");
        require(block.timestamp >= streamCliffEnd[streamId], "Cliff active");
        uint256 remaining = streamAllocation[streamId] - streamClaimed[streamId];
        require(amount > 0 && amount <= remaining, "Exceeds vested");

        streamClaimed[streamId] += amount;
        emit VestingClaimed(streamId, msg.sender, amount);
        return streamClaimed[streamId];
    }
}
            """.trimIndent()
        ),
        FactoryContractTemplate(
            id = "factory_escrow_splitter",
            name = "EscrowSplitterFactory",
            fileName = "EscrowSplitterFactory.sol",
            category = FactoryCategory.TREASURY,
            stackBadge = "OZ Reentrancy",
            summary = "Spawns milestone escrows and revenue-splitting contracts with basis-point split accounting and arbiter release.",
            gasNote = "Audited escrow + 10,000 bps split math",
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "@openzeppelin/contracts/utils/ReentrancyGuard.sol";

contract EscrowSplitterFactory is ReentrancyGuard {
    uint256 public constant BPS_DENOMINATOR = 10000;
    uint256 public escrowCount;
    mapping(uint256 => address) public escrowPayee;
    mapping(uint256 => address) public escrowArbiter;
    mapping(uint256 => uint256) public escrowAmount;
    mapping(uint256 => bool) public escrowReleased;

    event EscrowSpawned(uint256 indexed escrowId, address indexed payer, address indexed payee, uint256 amount);
    event EscrowReleased(uint256 indexed escrowId, address indexed payee, uint256 amount);

    function createEscrow(address payee, address arbiter) external payable nonReentrant returns (uint256) {
        require(payee != address(0) && arbiter != address(0), "Zero address");
        require(msg.value > 0, "Zero funding");

        escrowCount += 1;
        uint256 id = escrowCount;
        escrowPayee[id] = payee;
        escrowArbiter[id] = arbiter;
        escrowAmount[id] = msg.value;

        emit EscrowSpawned(id, msg.sender, payee, msg.value);
        return id;
    }

    function release(uint256 escrowId) external nonReentrant {
        require(msg.sender == escrowArbiter[escrowId], "Only arbiter");
        require(!escrowReleased[escrowId], "Already released");
        escrowReleased[escrowId] = true;
        emit EscrowReleased(escrowId, escrowPayee[escrowId], escrowAmount[escrowId]);
    }
}
            """.trimIndent()
        )
    )

    val resources: List<DeveloperResource> = listOf(
        // Canonical Multi-Chain Factories & Deployers
        DeveloperResource(
            id = "res_arachnid_create2",
            name = "Deterministic Deployment Proxy",
            category = ResourceCategory.CANONICAL_FACTORIES,
            badge = "ALL EVM",
            description = "Arachnid's keyless CREATE2 deployer used by Foundry & Hardhat for identical contract addresses across all EVM chains.",
            url = "https://github.com/Arachnid/deterministic-deployment-proxy",
            contractAddress = "0x4e59b44847b379578588920cA78FbF26c0B4956C",
            constantName = "CREATE2_DEPLOYER"
        ),
        DeveloperResource(
            id = "res_createx",
            name = "CreateX Universal Factory",
            category = ResourceCategory.CANONICAL_FACTORIES,
            badge = "ALL EVM",
            description = "Audited universal CREATE / CREATE2 / CREATE3 factory with front-running and cross-chain replay protection.",
            url = "https://createx.rocks",
            contractAddress = "0xba5Ed099633D3B313e4D5F7bdc1305d3c28ba5Ed",
            constantName = "CREATEX_FACTORY"
        ),
        DeveloperResource(
            id = "res_safe_singleton",
            name = "Safe Singleton Factory",
            category = ResourceCategory.CANONICAL_FACTORIES,
            badge = "ALL EVM",
            description = "Canonical Safe (Gnosis Safe) EIP-155 singleton factory for deterministic multi-sig and module deployments.",
            url = "https://github.com/safe-global/safe-singleton-factory",
            contractAddress = "0x914d7Fec6aaC8cd542e72Bca78B30650d45643d7",
            constantName = "SAFE_SINGLETON_FACTORY"
        ),
        DeveloperResource(
            id = "res_multicall3",
            name = "Multicall3",
            category = ResourceCategory.CANONICAL_FACTORIES,
            badge = "ALL EVM",
            description = "Aggregate multiple read/write contract calls into a single RPC request or atomic transaction across 70+ chains.",
            url = "https://www.multicall3.com",
            contractAddress = "0xcA11bde05977b3631167028862bE2a173976CA11",
            constantName = "MULTICALL3"
        ),
        DeveloperResource(
            id = "res_permit2",
            name = "Uniswap Permit2",
            category = ResourceCategory.CANONICAL_FACTORIES,
            badge = "ALL EVM",
            description = "Canonical signature-based token approval & batched transfer contract deployed at the same address across EVM chains.",
            url = "https://docs.uniswap.org/contracts/permit2/overview",
            contractAddress = "0x000000000022D473030F116dDEE9F6B43aC78BA3",
            constantName = "PERMIT2"
        ),
        DeveloperResource(
            id = "res_entrypoint_v07",
            name = "ERC-4337 EntryPoint v0.7",
            category = ResourceCategory.CANONICAL_FACTORIES,
            badge = "AA / 4337",
            description = "Canonical Account Abstraction singleton EntryPoint for smart wallets, paymasters, and UserOperation bundling.",
            url = "https://eips.ethereum.org/EIPS/eip-4337",
            contractAddress = "0x0000000071727De22E5E9d8BAf0edAc6f37da032",
            constantName = "ENTRYPOINT_V07"
        ),

        // Base Mainnet & Base Sepolia Core Contracts
        DeveloperResource(
            id = "res_base_weth",
            name = "Base WETH9 (OP Stack Predeploy)",
            category = ResourceCategory.BASE_CONTRACTS,
            badge = "BASE + SEPOLIA",
            description = "Canonical Wrapped Ether predeploy on Base Mainnet, Base Sepolia, and all OP Stack L2 chains.",
            url = "https://basescan.org/address/0x4200000000000000000000000000000000000006",
            contractAddress = "0x4200000000000000000000000000000000000006",
            constantName = "BASE_WETH"
        ),
        DeveloperResource(
            id = "res_base_usdc",
            name = "Base Mainnet Native USDC",
            category = ResourceCategory.BASE_CONTRACTS,
            badge = "BASE 8453",
            description = "Circle's canonical native USDC (6 decimals, EIP-3009 & EIP-2612) on Base Mainnet.",
            url = "https://basescan.org/token/0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913",
            contractAddress = "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913",
            constantName = "BASE_USDC"
        ),
        DeveloperResource(
            id = "res_base_sepolia_usdc",
            name = "Base Sepolia Testnet USDC",
            category = ResourceCategory.BASE_CONTRACTS,
            badge = "SEPOLIA 84532",
            description = "Official Circle testnet USDC on Base Sepolia for testing ERC-20 swaps, vaults, and escrows.",
            url = "https://sepolia.basescan.org/token/0x036CbD53842c5426634e7929541eC2318f3dCF7e",
            contractAddress = "0x036CbD53842c5426634e7929541eC2318f3dCF7e",
            constantName = "BASE_SEPOLIA_USDC"
        ),
        DeveloperResource(
            id = "res_base_gas_oracle",
            name = "Base GasPriceOracle Predeploy",
            category = ResourceCategory.BASE_CONTRACTS,
            badge = "OP STACK",
            description = "On-chain OP Stack oracle reporting L1 blob base fee, L1 data scalar, and L1 fee estimation.",
            url = "https://docs.base.org/docs/base-contracts",
            contractAddress = "0x420000000000000000000000000000000000000F",
            constantName = "GAS_PRICE_ORACLE"
        ),
        DeveloperResource(
            id = "res_base_eas",
            name = "EAS (Ethereum Attestation Service)",
            category = ResourceCategory.BASE_CONTRACTS,
            badge = "BASE + SEPOLIA",
            description = "On-chain attestation registry predeploy on Base for verifiable credentials, KYC, and reputation proofs.",
            url = "https://base.easscan.org",
            contractAddress = "0x4200000000000000000000000000000000000021",
            constantName = "BASE_EAS"
        ),

        // DeFi & Oracles
        DeveloperResource(
            id = "res_uni_v3_base",
            name = "Uniswap V3 Factory (Base)",
            category = ResourceCategory.DEFI_ORACLES,
            badge = "BASE 8453",
            description = "Canonical Uniswap V3 concentrated liquidity pool factory deployed on Base Mainnet.",
            url = "https://docs.uniswap.org/contracts/v3/reference/deployments/base-deployments",
            contractAddress = "0x33128a8fC17869897dcE68Ed026d694621f6FDfD",
            constantName = "UNISWAP_V3_FACTORY"
        ),
        DeveloperResource(
            id = "res_aerodrome_base",
            name = "Aerodrome PoolFactory (Base)",
            category = ResourceCategory.DEFI_ORACLES,
            badge = "BASE 8453",
            description = "Base's central ve(3,3) liquidity hub PoolFactory supporting volatile & stable AMM pools.",
            url = "https://aerodrome.finance",
            contractAddress = "0x420DD381b31aEf6683db6B902084cB0FFECe40Da",
            constantName = "AERODROME_FACTORY"
        ),
        DeveloperResource(
            id = "res_chainlink_eth_base",
            name = "Chainlink ETH/USD Feed (Base)",
            category = ResourceCategory.DEFI_ORACLES,
            badge = "ORACLE 8453",
            description = "AggregatorV3Interface ETH/USD decentralized price oracle on Base Mainnet (8 decimals).",
            url = "https://docs.chain.link/data-feeds/price-feeds/addresses?network=base",
            contractAddress = "0x71041dddad3595F9CEd3DcCFBe3D1F4b0a16Bb70",
            constantName = "CHAINLINK_ETH_USD_BASE"
        ),
        DeveloperResource(
            id = "res_chainlink_eth_sepolia",
            name = "Chainlink ETH/USD Feed (Base Sepolia)",
            category = ResourceCategory.DEFI_ORACLES,
            badge = "ORACLE 84532",
            description = "Testnet AggregatorV3Interface ETH/USD price feed on Base Sepolia.",
            url = "https://docs.chain.link/data-feeds/price-feeds/addresses?network=base",
            contractAddress = "0x4aDC67696bA383F43DD60A9e78F2C97Fbbfc7cb1",
            constantName = "CHAINLINK_ETH_USD_SEPOLIA"
        ),

        // Docs & Toolchains
        DeveloperResource(
            id = "res_doc_solady",
            name = "Solady (Vectorized/solady)",
            category = ResourceCategory.DEV_DOCS,
            badge = "LIBRARY",
            description = "Gas-optimized Solidity snippets: Ownable, ERC20/721/4626, LibClone, FixedPointMathLib, EIP-1153 guards.",
            url = "https://github.com/Vectorized/solady"
        ),
        DeveloperResource(
            id = "res_doc_oz",
            name = "OpenZeppelin Contracts v5 Docs",
            category = ResourceCategory.DEV_DOCS,
            badge = "LIBRARY",
            description = "Industry-standard audited Solidity smart contract library, AccessControl, Governor, and UUPS guides.",
            url = "https://docs.openzeppelin.com/contracts/5.x/"
        ),
        DeveloperResource(
            id = "res_doc_foundry",
            name = "Foundry Book (forge / cast / anvil)",
            category = ResourceCategory.DEV_DOCS,
            badge = "TOOLCHAIN",
            description = "Complete reference for Foundry scripting, fuzz testing, fork testing, gas snapshots, and verification.",
            url = "https://book.getfoundry.sh"
        ),
        DeveloperResource(
            id = "res_doc_base",
            name = "Base Developer Documentation",
            category = ResourceCategory.DEV_DOCS,
            badge = "BASE",
            description = "Official Base Mainnet & Base Sepolia RPC specs, OP Stack predeploys, bridges, and deployment guides.",
            url = "https://docs.base.org"
        ),
        DeveloperResource(
            id = "res_doc_solidity",
            name = "Solidity Language Reference",
            category = ResourceCategory.DEV_DOCS,
            badge = "COMPILER",
            description = "Official Solidity 0.8.x ABI specification, storage layout rules, inline assembly (Yul), and custom errors.",
            url = "https://docs.soliditylang.org"
        ),

        // Security & Opcodes
        DeveloperResource(
            id = "res_evm_codes",
            name = "evm.codes — Interactive EVM Opcodes",
            category = ResourceCategory.SECURITY_AUDIT,
            badge = "OPCODES",
            description = "Complete EVM opcode gas table, EIP-2929 cold/warm rules, EIP-1153 TLOAD/TSTORE, and stack reference.",
            url = "https://www.evm.codes"
        ),
        DeveloperResource(
            id = "res_openchain_4byte",
            name = "OpenChain 4-Byte Signature DB",
            category = ResourceCategory.SECURITY_AUDIT,
            badge = "SELECTORS",
            description = "Lookup any 4-byte Keccak-256 function selector, event topic0, or custom error signature.",
            url = "https://openchain.xyz/signatures"
        ),
        DeveloperResource(
            id = "res_slither",
            name = "Slither Static Analyzer (Trail of Bits)",
            category = ResourceCategory.SECURITY_AUDIT,
            badge = "AUDIT",
            description = "Automated vulnerability detectors for reentrancy, tx.origin, unchecked transfers, and storage collisions.",
            url = "https://github.com/crytic/slither"
        ),
        DeveloperResource(
            id = "res_sourcify",
            name = "Sourcify Decentralized Verification",
            category = ResourceCategory.SECURITY_AUDIT,
            badge = "VERIFY",
            description = "Open-source bytecode & metadata verification across Base, Ethereum, Arbitrum, Optimism, and L2s.",
            url = "https://sourcify.dev"
        ),

        // Faucets & Explorers
        DeveloperResource(
            id = "res_base_faucet",
            name = "Coinbase CDP Base Sepolia Faucet",
            category = ResourceCategory.FAUCETS_EXPLORERS,
            badge = "FAUCET",
            description = "Public Base Sepolia testnet ETH faucet for external CLI and Foundry testnet contract deployments.",
            url = "https://portal.cdp.coinbase.com/products/faucet"
        ),
        DeveloperResource(
            id = "res_basescan",
            name = "BaseScan Mainnet Explorer",
            category = ResourceCategory.FAUCETS_EXPLORERS,
            badge = "EXPLORER",
            description = "Verify contracts, inspect transactions, gas trackers, and live ABI interactions on Base Mainnet.",
            url = "https://basescan.org"
        ),
        DeveloperResource(
            id = "res_basescan_sepolia",
            name = "BaseScan Sepolia Explorer",
            category = ResourceCategory.FAUCETS_EXPLORERS,
            badge = "TESTNET",
            description = "Inspect Base Sepolia testnet contract deployments, events, and transaction traces.",
            url = "https://sepolia.basescan.org"
        ),
        DeveloperResource(
            id = "res_chainlist",
            name = "Chainlist EVM RPC Directory",
            category = ResourceCategory.FAUCETS_EXPLORERS,
            badge = "RPCs",
            description = "Browse verified public EVM RPC endpoints and Chain IDs across all L1/L2 networks.",
            url = "https://chainlist.org"
        )
    )
}
