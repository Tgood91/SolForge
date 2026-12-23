# SolForge

A **Solidity studio in your pocket** — a local Solidity compiler, in-memory EVM sandbox, smart contract test runner, and multi-chain EVM inspector, built as a native Android app in Kotlin + Jetpack Compose.

Write a contract on your phone, compile it on-device, run it in a local EVM, profile its gas, test it, and inspect live chains — no laptop, no cloud compiler, no keys leaving the device.

## What's inside

| Screen | What it does |
|---|---|
| **Editor** | Solidity editor with syntax highlighting and a workspace of contract files, persisted locally (Room) |
| **Artifacts** | Compile output — ABI, bytecode, and build artifacts from the on-device compiler |
| **Tests** | Local test runner that executes contract tests against the in-memory EVM |
| **Gas Profiler** | Per-function gas profiling so you can see what a call actually costs before you deploy |
| **Deploy** | Deployment flow for compiled contracts |
| **Chains** | Multi-chain EVM inspector with a built-in chain registry and RPC client |

## The compiler

SolForge ships its own Solidity toolchain written in Kotlin — no solc binary, no server round-trip:

- **Lexer + parser** (`SolidityLexer`, `SolidityParser`, `SolidityAst`)
- **Semantic analyzer** for type and symbol checking
- **EVM bytecode generator** (`EvmBytecodeGenerator`) with a pure-Kotlin **Keccak-256**
- **Standard libraries** bundled in-app, including OpenZeppelin and Solady sources, plus a factory/resource catalog

## The local EVM

An in-memory EVM (`LocalEvm`) runs compiled bytecode entirely on-device for testing and gas profiling, with a local test runner on top. For live networks, `EvmRpcClient` talks JSON-RPC to the chains in the registry.

**Chains in the registry:** SolForge Local EVM (31337), Base Sepolia, Base Mainnet, Ethereum Mainnet, Ethereum Sepolia, Ethereum Holesky, OP Mainnet, OP Sepolia, Arbitrum One, and more.

## Starter contracts

The workspace seeds with example contracts to compile and run immediately:

- `Counter.sol` + `CounterTest.sol`
- `EscrowVault.sol`
- `GovernanceRegistry.sol`
- `SoladyVault.sol` (Solady `Ownable` + transient reentrancy guard)

## Tech stack

- **Kotlin** + **Jetpack Compose** (Material 3)
- **Room** for the contract workspace database
- **Gradle** (Kotlin DSL) with version catalog (`gradle/libs.versions.toml`)
- **Robolectric** unit tests, including compiler + EVM tests (`SolForgeCompilerAndEvmTest`)
- Fonts: Space Grotesk, JetBrains Mono, Inter
- minSdk 24, targetSdk 37

## Running it

Open the project in Android Studio and run the `app` configuration, or from the command line:

```bash
./gradlew assembleDebug
./gradlew test
```

An optional `GEMINI_API_KEY` can be supplied via `.env` (see `.env.example`) for AI-assisted features; the compiler, local EVM, and test runner work fully offline without it.

## Project layout

```
app/src/main/java/com/example/
├── compiler/    # Lexer, parser, AST, semantic analyzer, bytecode gen, Keccak-256, stdlibs
├── evm/         # Local in-memory EVM, test runner, gas profiler, chain registry, RPC client
├── data/        # Room database, workspace repository, starter contracts
├── ui/
│   ├── screens/ # Editor, Artifacts, Tests, Gas Profiler, Deploy, Chains
│   ├── components/ # Syntax highlighter, libraries sheet
│   └── theme/
├── viewmodel/   # StudioViewModel
└── MainActivity.kt
```

## GitHub Codespaces (lightweight)

SolForge includes a minimal [`.devcontainer/devcontainer.json`](.devcontainer/devcontainer.json) (Java 21 + Android CLI tools, no emulator bloat) so you can compile, test, and lint from the browser:

1. Open the repo in **Code → Codespaces → Create codespace on main**.
2. Wait for `.devcontainer/post-create.sh` to set up `local.properties` and a gitignored `debug.keystore`.
3. Run:
   ```bash
   ./gradlew test
   ./gradlew lintDebug
   ./gradlew assembleDebug
   ```

## Helpful repositories

| Repository | Why it's useful with SolForge |
|---|---|
| [OpenZeppelin/openzeppelin-contracts](https://github.com/OpenZeppelin/openzeppelin-contracts) | Audited ERC-20/721/1155, access control, and security primitives (bundled reference patterns) |
| [Vectorized/solady](https://github.com/Vectorized/solady) | Gas-optimized Solidity libraries (`Ownable`, `ReentrancyGuardTransient`, `ECDSA`, `SafeTransferLib`) |
| [foundry-rs/foundry](https://github.com/foundry-rs/foundry) | Fast Solidity toolkit (`forge`, `cast`, `anvil`) matching SolForge's exported deploy scripts |
| [ethereum-lists/chains](https://github.com/ethereum-lists/chains) | Canonical EVM chain IDs, RPC metadata, and explorer definitions |
| [pcaversaccio/createx](https://github.com/pcaversaccio/createx) | Deterministic `CREATE2` / `CREATE3` factory deployments across EVM chains |
| [mds1/multicall](https://github.com/mds1/multicall) | Batched on-chain reads via `Multicall3` |
| [devcontainers/templates](https://github.com/devcontainers/templates) | Minimal, fast devcontainer templates for keeping Codespaces lightweight |

## Safety note

SolForge is a development and learning tool. The local EVM is a sandbox — test here first, and always audit and test on a testnet (Base Sepolia / Ethereum Sepolia are in the registry) before anything touches mainnet funds.
