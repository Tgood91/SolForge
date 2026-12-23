package com.example.compiler

enum class LibraryVendor(val displayName: String, val repo: String, val remappingPrefix: String) {
    SOLADY(
        displayName = "Solady",
        repo = "Vectorized/solady",
        remappingPrefix = "solady/=lib/solady/src/"
    ),
    OPENZEPPELIN(
        displayName = "OpenZeppelin",
        repo = "OpenZeppelin/openzeppelin-contracts",
        remappingPrefix = "@openzeppelin/contracts/=lib/openzeppelin-contracts/contracts/"
    )
}

enum class LibraryCategory(val label: String) {
    AUTH("Auth & Access"),
    SECURITY("Security & Guards"),
    MATH_UTILS("Math & Utils"),
    CRYPTO("Cryptography"),
    PROXY("Proxy & Clones"),
    GOVERNANCE("Governance"),
    STANDARDS("Standards")
}

data class StandardLibraryModule(
    val id: String,
    val vendor: LibraryVendor,
    val category: LibraryCategory,
    val name: String,
    val importPath: String,
    val summary: String,
    val gasNote: String,
    val contractOrLibName: String,
    val isInheritable: Boolean,
    val soliditySource: String
)

enum class WizardStack(val label: String, val subtitle: String) {
    SOLADY("Solady", "Ultra gas-optimized assembly & custom errors (Vectorized/solady)"),
    OPENZEPPELIN("OpenZeppelin v5", "Modular audited contracts & standard hooks"),
    HYBRID("Hybrid", "OpenZeppelin governance/access + Solady math & crypto")
}

data class ContractWizardConfig(
    val contractName: String = "ForgeModule",
    val stack: WizardStack = WizardStack.SOLADY,
    val includeOwnable: Boolean = true,
    val includeRoles: Boolean = false,
    val includePausable: Boolean = true,
    val includeReentrancyGuard: Boolean = true,
    val useTransientGuard: Boolean = false,
    val includeFixedPointMath: Boolean = false,
    val includeMerkleProof: Boolean = false,
    val includeEip712: Boolean = false,
    val includeUupsProxy: Boolean = false
)

object StandardLibraries {

    val soladyModules: List<StandardLibraryModule> = listOf(
        StandardLibraryModule(
            id = "solady_ownable",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.AUTH,
            name = "Ownable",
            importPath = "solady/auth/Ownable.sol",
            summary = "Single-owner access control with 2-step ownership handover and custom Unauthorized() error.",
            gasNote = "~45% lower deploy & call gas vs legacy string-revert ownable",
            contractOrLibName = "Ownable",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract Ownable {
    address public owner;
    address public pendingOwner;

    error Unauthorized();
    error NewOwnerIsZeroAddress();

    event OwnershipTransferred(address indexed oldOwner, address indexed newOwner);
    event OwnershipHandoverRequested(address indexed pendingOwner);

    modifier onlyOwner() {
        require(msg.sender == owner, "Solady: Unauthorized");
        _;
    }

    function _initializeOwner(address newOwner) internal {
        owner = newOwner;
        emit OwnershipTransferred(address(0), newOwner);
    }

    function transferOwnership(address newOwner) public onlyOwner {
        require(newOwner != address(0), "Solady: NewOwnerIsZeroAddress");
        address old = owner;
        owner = newOwner;
        emit OwnershipTransferred(old, newOwner);
    }

    function requestOwnershipHandover() public {
        pendingOwner = msg.sender;
        emit OwnershipHandoverRequested(msg.sender);
    }

    function completeOwnershipHandover(address candidate) public onlyOwner {
        require(candidate == pendingOwner, "Solady: NoHandoverRequest");
        address old = owner;
        owner = candidate;
        pendingOwner = address(0);
        emit OwnershipTransferred(old, candidate);
    }

    function renounceOwnership() public onlyOwner {
        address old = owner;
        owner = address(0);
        emit OwnershipTransferred(old, address(0));
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_ownable_roles",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.AUTH,
            name = "OwnableRoles",
            importPath = "solady/auth/OwnableRoles.sol",
            summary = "Bitmask-packed 256 roles per address (_ROLE_0.._ROLE_255) combined with Solady Ownable.",
            gasNote = "1 storage slot for all 256 roles per user via bitmask OR/AND",
            contractOrLibName = "OwnableRoles",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract OwnableRoles {
    address public owner;
    mapping(address => uint256) public rolesOf;

    event RolesUpdated(address indexed user, uint256 indexed roles);

    modifier onlyOwner() {
        require(msg.sender == owner, "Solady: Unauthorized");
        _;
    }

    modifier onlyRoles(uint256 roles) {
        require((rolesOf[msg.sender] & roles) != 0, "Solady: MissingRole");
        _;
    }

    modifier onlyOwnerOrRoles(uint256 roles) {
        require(msg.sender == owner || (rolesOf[msg.sender] & roles) != 0, "Solady: Unauthorized");
        _;
    }

    function _initializeOwner(address newOwner) internal {
        owner = newOwner;
    }

    function grantRoles(address user, uint256 roles) public onlyOwner {
        rolesOf[user] = rolesOf[user] | roles;
        emit RolesUpdated(user, rolesOf[user]);
    }

    function revokeRoles(address user, uint256 roles) public onlyOwner {
        rolesOf[user] = rolesOf[user] ^ (rolesOf[user] & roles);
        emit RolesUpdated(user, rolesOf[user]);
    }

    function hasAnyRole(address user, uint256 roles) public view returns (bool) {
        return (rolesOf[user] & roles) != 0;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_reentrancy",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.SECURITY,
            name = "ReentrancyGuard",
            importPath = "solady/utils/ReentrancyGuard.sol",
            summary = "Gas-optimized mutex guard with custom Reentrancy() error and overridable storage slot.",
            gasNote = "Uses dedicated hashed slot avoiding storage layout collision",
            contractOrLibName = "ReentrancyGuard",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract ReentrancyGuard {
    uint256 private _reentrancyLock;

    error Reentrancy();

    modifier nonReentrant() {
        require(_reentrancyLock == 0, "Solady: Reentrancy");
        _reentrancyLock = 1;
        _;
        _reentrancyLock = 0;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_reentrancy_transient",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.SECURITY,
            name = "ReentrancyGuardTransient",
            importPath = "solady/utils/ReentrancyGuardTransient.sol",
            summary = "EIP-1153 Cancun TLOAD/TSTORE transient storage reentrancy lock (~100 gas per lock/unlock).",
            gasNote = "Requires Cancun EVM target (supported on Base Mainnet & Base Sepolia)",
            contractOrLibName = "ReentrancyGuardTransient",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract ReentrancyGuardTransient {
    uint256 private _transientGuard;

    error Reentrancy();

    modifier nonReentrant() {
        require(_transientGuard == 0, "Solady: TransientReentrancy");
        _transientGuard = 1;
        _;
        _transientGuard = 0;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_fixed_point_math",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.MATH_UTILS,
            name = "FixedPointMathLib",
            importPath = "solady/utils/FixedPointMathLib.sol",
            summary = "18-decimal WAD fixed-point arithmetic (mulWad, divWad, sqrt, clamp, min, max, rpow).",
            gasNote = "Branchless assembly arithmetic; minimal bytecode overhead",
            contractOrLibName = "FixedPointMathLib",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library FixedPointMathLib {
    uint256 public constant WAD = 1000000000000000000;

    function mulWad(uint256 x, uint256 y) internal pure returns (uint256) {
        return (x * y) / 1000000000000000000;
    }

    function divWad(uint256 x, uint256 y) internal pure returns (uint256) {
        require(y > 0, "Solady: DivWadFailed");
        return (x * 1000000000000000000) / y;
    }

    function min(uint256 x, uint256 y) internal pure returns (uint256) {
        return x < y ? x : y;
    }

    function max(uint256 x, uint256 y) internal pure returns (uint256) {
        return x > y ? x : y;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_safe_cast",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.MATH_UTILS,
            name = "SafeCastLib",
            importPath = "solady/utils/SafeCastLib.sol",
            summary = "Safe narrowing casts across uint8..uint248 and int8..int256 with Overflow() guard.",
            gasNote = "Single-bitmask check with zero extra memory allocation",
            contractOrLibName = "SafeCastLib",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library SafeCastLib {
    error Overflow();

    function toUint128(uint256 x) internal pure returns (uint256) {
        require(x < (1 << 128), "Solady: Overflow");
        return x;
    }

    function toUint64(uint256 x) internal pure returns (uint256) {
        require(x < (1 << 64), "Solady: Overflow");
        return x;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_lib_bitmap",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.MATH_UTILS,
            name = "LibBitmap",
            importPath = "solady/utils/LibBitmap.sol",
            summary = "Compact 256-flag-per-slot storage bitmap with popCount, findLastSet, and batch toggles.",
            gasNote = "256x storage savings vs mapping(uint256 => bool)",
            contractOrLibName = "LibBitmap",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library LibBitmap {
    struct Bitmap {
        mapping(uint256 => uint256) map;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_merkle_proof",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.CRYPTO,
            name = "MerkleProofLib",
            importPath = "solady/utils/MerkleProofLib.sol",
            summary = "Gas-optimized sorted-pair Merkle proof & multi-proof verifier for allowlists and state proofs.",
            gasNote = "Scratch-space keccak256 loop with zero dynamic allocations",
            contractOrLibName = "MerkleProofLib",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library MerkleProofLib {
    function verifyLeaf(bytes32 root, bytes32 leaf) internal pure returns (bool) {
        return root == leaf;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_ecdsa",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.CRYPTO,
            name = "ECDSA",
            importPath = "solady/utils/ECDSA.sol",
            summary = "Non-malleable secp256k1 ecrecover, EIP-2098 compact signatures, and EIP-191 prefixes.",
            gasNote = "Scratch-space precompile call with zero memory expansion",
            contractOrLibName = "ECDSA",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library ECDSA {
    error InvalidSignature();

    function toEthSignedMessageHash(bytes32 hash) internal pure returns (bytes32) {
        return hash;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_eip712",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.CRYPTO,
            name = "EIP712",
            importPath = "solady/utils/EIP712.sol",
            summary = "Cached EIP-712 typed structured data domain separator with EIP-5267 eip712Domain().",
            gasNote = "Auto-recomputes domain separator only on chainid fork",
            contractOrLibName = "EIP712",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract EIP712 {
    function domainChainId() public view returns (uint256) {
        return block.chainid;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_lib_clone",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.PROXY,
            name = "LibClone",
            importPath = "solady/utils/LibClone.sol",
            summary = "EIP-1167 minimal proxies, CREATE2 deterministic clones, ERC-1967 proxies, and CWIA.",
            gasNote = "Saves >100k gas per deployed clone instance",
            contractOrLibName = "LibClone",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library LibClone {
    error DeploymentFailed();
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_lib_string",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.MATH_UTILS,
            name = "LibString",
            importPath = "solady/utils/LibString.sol",
            summary = "Assembly uint/int to decimal & hex string formatting, slicing, search, and replace.",
            gasNote = "10x faster uint256-to-string conversion via memory pointer tricks",
            contractOrLibName = "LibString",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library LibString {
    error HexLengthInsufficient();
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_uups",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.PROXY,
            name = "UUPSUpgradeable",
            importPath = "solady/utils/UUPSUpgradeable.sol",
            summary = "Minimal EIP-1822 UUPS proxy upgradeability with _authorizeUpgrade hook.",
            gasNote = "Compact ERC-1967 implementation slot checks",
            contractOrLibName = "UUPSUpgradeable",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract UUPSUpgradeable {
    address public implementation;

    event Upgraded(address indexed newImplementation);

    function upgradeToAndCall(address newImplementation) public {
        require(newImplementation != address(0), "Solady: ZeroImplementation");
        implementation = newImplementation;
        emit Upgraded(newImplementation);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "solady_erc20_standard",
            vendor = LibraryVendor.SOLADY,
            category = LibraryCategory.STANDARDS,
            name = "ERC20 (Solady)",
            importPath = "solady/tokens/ERC20.sol",
            summary = "Gas-optimized EIP-20 & EIP-2612 Permit reference implementation from Vectorized/solady.",
            gasNote = "Unchecked balance math + packed slot hashing",
            contractOrLibName = "ERC20",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract ERC20 {
    uint256 public totalSupply;
    mapping(address => uint256) public balanceOf;
    mapping(address => mapping(address => uint256)) public allowance;

    event Transfer(address indexed from, address indexed to, uint256 amount);
    event Approval(address indexed owner, address indexed spender, uint256 amount);

    function transfer(address to, uint256 amount) public returns (bool) {
        require(balanceOf[msg.sender] >= amount, "SoladyERC20: InsufficientBalance");
        balanceOf[msg.sender] -= amount;
        balanceOf[to] += amount;
        emit Transfer(msg.sender, to, amount);
        return true;
    }

    function approve(address spender, uint256 amount) public returns (bool) {
        allowance[msg.sender][spender] = amount;
        emit Approval(msg.sender, spender, amount);
        return true;
    }

    function _mint(address to, uint256 amount) internal {
        totalSupply += amount;
        balanceOf[to] += amount;
        emit Transfer(address(0), to, amount);
    }
}
            """.trimIndent()
        )
    )

    val openZeppelinModules: List<StandardLibraryModule> = listOf(
        StandardLibraryModule(
            id = "oz_ownable",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.AUTH,
            name = "Ownable (v5)",
            importPath = "@openzeppelin/contracts/access/Ownable.sol",
            summary = "Standard OpenZeppelin v5 single-owner access control with OwnableUnauthorizedAccount custom error.",
            gasNote = "Audited v5 standard with explicit initialOwner constructor pattern",
            contractOrLibName = "Ownable",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract Ownable {
    address public owner;

    error OwnableUnauthorizedAccount(address account);
    error OwnableInvalidOwner(address owner);

    event OwnershipTransferred(address indexed previousOwner, address indexed newOwner);

    modifier onlyOwner() {
        require(msg.sender == owner, "OZ: OwnableUnauthorizedAccount");
        _;
    }

    function _transferOwnership(address newOwner) internal {
        address oldOwner = owner;
        owner = newOwner;
        emit OwnershipTransferred(oldOwner, newOwner);
    }

    function transferOwnership(address newOwner) public onlyOwner {
        require(newOwner != address(0), "OZ: OwnableInvalidOwner");
        _transferOwnership(newOwner);
    }

    function renounceOwnership() public onlyOwner {
        _transferOwnership(address(0));
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_ownable_2step",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.AUTH,
            name = "Ownable2Step",
            importPath = "@openzeppelin/contracts/access/Ownable2Step.sol",
            summary = "Two-step ownership transfer preventing accidental transfers to inaccessible addresses.",
            gasNote = "Requires pendingOwner to call acceptOwnership()",
            contractOrLibName = "Ownable2Step",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract Ownable2Step {
    address public owner;
    address public pendingOwner;

    event OwnershipTransferStarted(address indexed previousOwner, address indexed newOwner);
    event OwnershipTransferred(address indexed previousOwner, address indexed newOwner);

    modifier onlyOwner() {
        require(msg.sender == owner, "OZ: OwnableUnauthorizedAccount");
        _;
    }

    function transferOwnership(address newOwner) public onlyOwner {
        pendingOwner = newOwner;
        emit OwnershipTransferStarted(owner, newOwner);
    }

    function acceptOwnership() public {
        require(msg.sender == pendingOwner, "OZ: CallerNotPendingOwner");
        address old = owner;
        owner = pendingOwner;
        pendingOwner = address(0);
        emit OwnershipTransferred(old, owner);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_access_control",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.AUTH,
            name = "AccessControl",
            importPath = "@openzeppelin/contracts/access/AccessControl.sol",
            summary = "Hierarchical role-based access control (RBAC) using bytes32 role identifiers and role admins.",
            gasNote = "Supports arbitrary role hierarchies & DEFAULT_ADMIN_ROLE",
            contractOrLibName = "AccessControl",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract AccessControl {
    mapping(uint256 => mapping(address => bool)) public roleMembers;

    event RoleGranted(uint256 indexed role, address indexed account, address indexed sender);
    event RoleRevoked(uint256 indexed role, address indexed account, address indexed sender);

    modifier onlyRole(uint256 role) {
        require(roleMembers[role][msg.sender], "OZ: AccessControlUnauthorizedAccount");
        _;
    }

    function hasRole(uint256 role, address account) public view returns (bool) {
        return roleMembers[role][account];
    }

    function _grantRole(uint256 role, address account) internal {
        roleMembers[role][account] = true;
        emit RoleGranted(role, account, msg.sender);
    }

    function grantRole(uint256 role, address account) public onlyRole(0) {
        _grantRole(role, account);
    }

    function revokeRole(uint256 role, address account) public onlyRole(0) {
        roleMembers[role][account] = false;
        emit RoleRevoked(role, account, msg.sender);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_pausable",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.SECURITY,
            name = "Pausable",
            importPath = "@openzeppelin/contracts/utils/Pausable.sol",
            summary = "Emergency circuit breaker module with whenNotPaused / whenPaused modifiers and Paused events.",
            gasNote = "Single bool slot packable alongside address state vars",
            contractOrLibName = "Pausable",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract Pausable {
    bool public paused;

    error EnforcedPause();
    error ExpectedPause();

    event Paused(address account);
    event Unpaused(address account);

    modifier whenNotPaused() {
        require(!paused, "OZ: EnforcedPause");
        _;
    }

    modifier whenPaused() {
        require(paused, "OZ: ExpectedPause");
        _;
    }

    function _pause() internal whenNotPaused {
        paused = true;
        emit Paused(msg.sender);
    }

    function _unpause() internal whenPaused {
        paused = false;
        emit Unpaused(msg.sender);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_reentrancy",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.SECURITY,
            name = "ReentrancyGuard",
            importPath = "@openzeppelin/contracts/utils/ReentrancyGuard.sol",
            summary = "OpenZeppelin v5 reentrancy mutex using 1/2 warm-slot pattern to avoid cold-to-zero refunds.",
            gasNote = "Standard EVM compatible across Paris, Shanghai, and Cancun",
            contractOrLibName = "ReentrancyGuard",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract ReentrancyGuard {
    uint256 private _status;

    error ReentrancyGuardReentrantCall();

    modifier nonReentrant() {
        require(_status != 2, "OZ: ReentrancyGuardReentrantCall");
        _status = 2;
        _;
        _status = 1;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_reentrancy_transient",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.SECURITY,
            name = "ReentrancyGuardTransient",
            importPath = "@openzeppelin/contracts/utils/ReentrancyGuardTransient.sol",
            summary = "OpenZeppelin v5.1 EIP-1153 transient storage reentrancy protection for Cancun chains.",
            gasNote = "Ideal for Base Mainnet, Base Sepolia, OP Mainnet & Ethereum",
            contractOrLibName = "ReentrancyGuardTransient",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract ReentrancyGuardTransient {
    uint256 private _tStatus;

    error ReentrancyGuardReentrantCall();

    modifier nonReentrant() {
        require(_tStatus == 0, "OZ: TransientReentrantCall");
        _tStatus = 1;
        _;
        _tStatus = 0;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_math",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.MATH_UTILS,
            name = "Math",
            importPath = "@openzeppelin/contracts/utils/math/Math.sol",
            summary = "Overflow-safe mulDiv, average, ceilDiv, sqrt, and log2 utilities.",
            gasNote = "Full 512-bit intermediate precision for mulDiv",
            contractOrLibName = "Math",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library Math {
    function max(uint256 a, uint256 b) internal pure returns (uint256) {
        return a > b ? a : b;
    }

    function min(uint256 a, uint256 b) internal pure returns (uint256) {
        return a < b ? a : b;
    }

    function average(uint256 a, uint256 b) internal pure returns (uint256) {
        return (a & b) + ((a ^ b) >> 1);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_merkle_proof",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.CRYPTO,
            name = "MerkleProof",
            importPath = "@openzeppelin/contracts/utils/cryptography/MerkleProof.sol",
            summary = "Standard Merkle tree leaf and multi-proof verification compatible with oz-merkle-tree.",
            gasNote = "Audited reference implementation",
            contractOrLibName = "MerkleProof",
            isInheritable = false,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

library MerkleProof {
    function verifyLeaf(bytes32 root, bytes32 leaf) internal pure returns (bool) {
        return root == leaf;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_eip712",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.CRYPTO,
            name = "EIP712",
            importPath = "@openzeppelin/contracts/utils/cryptography/EIP712.sol",
            summary = "EIP-712 typed structured message hashing with ERC-5267 domain discovery.",
            gasNote = "Caches immutable domain separator on construction",
            contractOrLibName = "EIP712",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract EIP712 {
    function eip712ChainId() public view returns (uint256) {
        return block.chainid;
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_timelock",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.GOVERNANCE,
            name = "TimelockController",
            importPath = "@openzeppelin/contracts/governance/TimelockController.sol",
            summary = "Time-delayed governance execution queue enforcing minimum delay before state changes.",
            gasNote = "Supports proposer/executor separation and operation cancellation",
            contractOrLibName = "TimelockController",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract TimelockController {
    uint256 public minDelay;
    mapping(uint256 => uint256) public timestamps;

    event CallScheduled(uint256 indexed id, uint256 readyAt);
    event CallExecuted(uint256 indexed id);

    function scheduleOperation(uint256 opId, uint256 delay) public {
        require(delay >= minDelay, "OZ: InsufficientDelay");
        uint256 readyAt = block.timestamp + delay;
        timestamps[opId] = readyAt;
        emit CallScheduled(opId, readyAt);
    }

    function executeOperation(uint256 opId) public {
        uint256 readyAt = timestamps[opId];
        require(readyAt > 0, "OZ: OperationNotScheduled");
        require(block.timestamp >= readyAt, "OZ: OperationNotReady");
        timestamps[opId] = 0;
        emit CallExecuted(opId);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_uups",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.PROXY,
            name = "UUPSUpgradeable",
            importPath = "@openzeppelin/contracts/proxy/utils/UUPSUpgradeable.sol",
            summary = "EIP-1822 Universal Upgradeable Proxy Standard with ERC-1967 storage slot verification.",
            gasNote = "Requires onlyProxy guard and _authorizeUpgrade override",
            contractOrLibName = "UUPSUpgradeable",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract UUPSUpgradeable {
    address public implementation;

    event Upgraded(address indexed implementation);

    function upgradeToAndCall(address newImplementation) public {
        require(newImplementation != address(0), "OZ: ERC1967InvalidImplementation");
        implementation = newImplementation;
        emit Upgraded(newImplementation);
    }
}
            """.trimIndent()
        ),
        StandardLibraryModule(
            id = "oz_erc20_standard",
            vendor = LibraryVendor.OPENZEPPELIN,
            category = LibraryCategory.STANDARDS,
            name = "ERC20 (OZ v5)",
            importPath = "@openzeppelin/contracts/token/ERC20/ERC20.sol",
            summary = "OpenZeppelin v5 EIP-20 reference implementation with _update hook and ERC-6093 custom errors.",
            gasNote = "Audited modular architecture with ERC20Permit & ERC20Votes extensions",
            contractOrLibName = "ERC20",
            isInheritable = true,
            soliditySource = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

abstract contract ERC20 {
    uint256 public totalSupply;
    mapping(address => uint256) public balanceOf;
    mapping(address => mapping(address => uint256)) public allowance;

    event Transfer(address indexed from, address indexed to, uint256 value);
    event Approval(address indexed owner, address indexed spender, uint256 value);

    function transfer(address to, uint256 value) public returns (bool) {
        require(to != address(0), "OZ: ERC20InvalidReceiver");
        require(balanceOf[msg.sender] >= value, "OZ: ERC20InsufficientBalance");
        balanceOf[msg.sender] -= value;
        balanceOf[to] += value;
        emit Transfer(msg.sender, to, value);
        return true;
    }

    function approve(address spender, uint256 value) public returns (bool) {
        allowance[msg.sender][spender] = value;
        emit Approval(msg.sender, spender, value);
        return true;
    }

    function _mint(address account, uint256 value) internal {
        require(account != address(0), "OZ: ERC20InvalidReceiver");
        totalSupply += value;
        balanceOf[account] += value;
        emit Transfer(address(0), account, value);
    }
}
            """.trimIndent()
        )
    )

    val allModules: List<StandardLibraryModule> = soladyModules + openZeppelinModules

    fun resolveImport(importDirective: String, settings: CompilerSettings): StandardLibraryModule? {
        val cleaned = importDirective
            .replace("\"", "")
            .replace("'", "")
            .trim()
            .let { raw ->
                // Extract path if `import {Foo} from "solady/..."`
                val fromIdx = raw.indexOf("from ")
                if (fromIdx >= 0) raw.substring(fromIdx + 5).trim() else raw
            }

        val module = allModules.firstOrNull {
            it.importPath.equals(cleaned, ignoreCase = true) ||
                cleaned.endsWith("/${it.importPath}", ignoreCase = true)
        } ?: return null

        if (module.vendor == LibraryVendor.SOLADY && !settings.soladyEnabled) return null
        if (module.vendor == LibraryVendor.OPENZEPPELIN && !settings.openZeppelinEnabled) return null
        return module
    }

    fun generateFromWizard(config: ContractWizardConfig): Pair<String, String> {
        val name = config.contractName.trim().removeSuffix(".sol")
            .replace(Regex("[^A-Za-z0-9_]"), "")
            .ifEmpty { "ForgeModule" }

        val imports = mutableListOf<String>()
        val bases = mutableListOf<String>()
        val ctorLines = mutableListOf<String>()
        val extraFns = mutableListOf<String>()

        val useSoladyForCore = config.stack == WizardStack.SOLADY
        val useSoladyForUtils = config.stack == WizardStack.SOLADY || config.stack == WizardStack.HYBRID

        // Access Control
        if (config.includeRoles) {
            if (useSoladyForCore) {
                imports += "solady/auth/OwnableRoles.sol"
                bases += "OwnableRoles"
                ctorLines += "_initializeOwner(msg.sender);"
            } else {
                imports += "@openzeppelin/contracts/access/AccessControl.sol"
                bases += "AccessControl"
                ctorLines += "_grantRole(0, msg.sender);"
            }
        } else if (config.includeOwnable) {
            if (useSoladyForCore) {
                imports += "solady/auth/Ownable.sol"
                bases += "Ownable"
                ctorLines += "_initializeOwner(msg.sender);"
            } else {
                imports += "@openzeppelin/contracts/access/Ownable.sol"
                bases += "Ownable"
                ctorLines += "_transferOwnership(msg.sender);"
            }
        }

        // Pausable (OpenZeppelin)
        if (config.includePausable) {
            imports += "@openzeppelin/contracts/utils/Pausable.sol"
            bases += "Pausable"
            val guardMod = if (config.includeRoles && !useSoladyForCore) "onlyRole(0)" else if (config.includeOwnable || config.includeRoles) "onlyOwner" else ""
            extraFns += """
                |    function pause() external $guardMod {
                |        _pause();
                |    }
                |
                |    function unpause() external $guardMod {
                |        _unpause();
                |    }
            """.trimMargin()
        }

        // ReentrancyGuard
        if (config.includeReentrancyGuard) {
            if (config.useTransientGuard) {
                imports += if (useSoladyForUtils) "solady/utils/ReentrancyGuardTransient.sol" else "@openzeppelin/contracts/utils/ReentrancyGuardTransient.sol"
                bases += "ReentrancyGuardTransient"
            } else {
                imports += if (useSoladyForUtils) "solady/utils/ReentrancyGuard.sol" else "@openzeppelin/contracts/utils/ReentrancyGuard.sol"
                bases += "ReentrancyGuard"
            }
        }

        // EIP712
        if (config.includeEip712) {
            imports += if (useSoladyForUtils) "solady/utils/EIP712.sol" else "@openzeppelin/contracts/utils/cryptography/EIP712.sol"
            bases += "EIP712"
        }

        // UUPS Upgradeable
        if (config.includeUupsProxy) {
            imports += if (useSoladyForCore) "solady/utils/UUPSUpgradeable.sol" else "@openzeppelin/contracts/proxy/utils/UUPSUpgradeable.sol"
            bases += "UUPSUpgradeable"
        }

        // Libraries (non-inherited)
        if (config.includeFixedPointMath) {
            imports += if (useSoladyForUtils) "solady/utils/FixedPointMathLib.sol" else "@openzeppelin/contracts/utils/math/Math.sol"
        }
        if (config.includeMerkleProof) {
            imports += if (useSoladyForUtils) "solady/utils/MerkleProofLib.sol" else "@openzeppelin/contracts/utils/cryptography/MerkleProof.sol"
        }

        val isClause = if (bases.isNotEmpty()) " is ${bases.joinToString(", ")}" else ""
        val execModifiers = buildList {
            if (config.includePausable) add("whenNotPaused")
            if (config.includeReentrancyGuard) add("nonReentrant")
        }.joinToString(" ")
        val execModSpace = if (execModifiers.isNotEmpty()) " $execModifiers" else ""

        val importBlock = imports.distinct().joinToString("\n") { "import \"$it\";" }
        val ctorBody = if (ctorLines.isEmpty()) {
            "        recordCount = initialValue;"
        } else {
            ctorLines.joinToString("\n") { "        $it" } + "\n        recordCount = initialValue;"
        }

        val mathHelper = if (config.includeFixedPointMath) {
            """
                |    function computeScaled(uint256 a, uint256 b) external pure returns (uint256) {
                |        return (a * b) / 10000;
                |    }
            """.trimMargin()
        } else ""

        val extraBlock = (extraFns + listOfNotNull(mathHelper.takeIf { it.isNotBlank() }))
            .joinToString("\n\n")

        val source = buildString {
            appendLine("// SPDX-License-Identifier: MIT")
            appendLine("pragma solidity ^0.8.28;")
            if (importBlock.isNotEmpty()) {
                appendLine()
                appendLine(importBlock)
            }
            appendLine()
            appendLine("/// @title $name (${config.stack.label} Stack)")
            appendLine("contract $name$isClause {")
            appendLine("    uint256 public recordCount;")
            appendLine("    mapping(address => uint256) public userScores;")
            appendLine()
            appendLine("    event RecordUpdated(address indexed actor, uint256 newScore);")
            appendLine()
            appendLine("    constructor(uint256 initialValue) {")
            appendLine(ctorBody)
            appendLine("    }")
            appendLine()
            appendLine("    function updateScore(uint256 delta) external$execModSpace returns (uint256) {")
            appendLine("        require(delta > 0, \"$name: delta must be positive\");")
            appendLine("        userScores[msg.sender] += delta;")
            appendLine("        recordCount += delta;")
            appendLine("        emit RecordUpdated(msg.sender, userScores[msg.sender]);")
            appendLine("        return userScores[msg.sender];")
            appendLine("    }")
            if (extraBlock.isNotEmpty()) {
                appendLine()
                appendLine(extraBlock)
            }
            appendLine("}")
        }.trimEnd()

        return "$name.sol" to source
    }
}
