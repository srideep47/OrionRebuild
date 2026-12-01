# Build Linux ARM64 agents from source

These recipes produce standalone command-line tools for Orion's **Ubuntu ARM64 guest**. The build host used for QA is x86_64 Ubuntu 24.04 with an AArch64 cross toolchain. The resulting programs target glibc, which the guest provides. The Android APK build is separate.

| Agent | Public source in this checkout | Rust | Cargo artifact |
| --- | --- | --- | --- |
| Codex | [OpenAI 0.172.0](https://github.com/openai/codex/tree/3d86e43b075adeba2193ec5c22ac92f55afd82e6) in `upstream/codex` | 1.99.1 | `codex`, `codex-code-mode-host` and `bwrap` |
| Grok Build | [xAI 1.0.45](https://github.com/xai-org/grok-build/tree/2bdd1d6a6369de0e8c68132ea4539e9abd9e14a8) in `upstream/grok-build` | 1.94.0 | `xai-grok-pager-bin` produces `xai-grok-pager`, packaged as `grok` |

## Prepare a Linux builder

Use a Linux filesystem for the checkout, Cargo cache and build output. Have Git, Bash, Python 3.12+, rustup, a host C/C++ toolchain and `protoc` available. The cross build also uses Clang/libclang, CMake, Make, pkg-config, LLD, GNU binutils, `aarch64-linux-gnu-gcc` and `aarch64-linux-gnu-g++`. On Ubuntu Noble these come from `build-essential clang libclang-dev cmake pkg-config lld protobuf-compiler gcc-aarch64-linux-gnu g++-aarch64-linux-gnu binutils-aarch64-linux-gnu`. Use an ARM64 sysroot compatible with the guest. QA used Noble's arm64 development packages `libcap-dev libssl-dev zlib1g-dev libasound2-dev libsqlite3-dev libzstd-dev`. An amd64 Noble container needs the amd64 archive and the Ubuntu Ports archive for arm64 in its multiarch configuration.

From the root of this Orion checkout, initialize just the provider you plan to build. Cargo fetches its public dependency graph on a cold cache.

```bash
git submodule update --init upstream/codex       # or upstream/grok-build
rustup toolchain install 1.99.1 --profile minimal --target aarch64-unknown-linux-gnu
# For Grok use 1.94.0 in the preceding command.
```

## Build and check

```bash
bash tools/agents/build-arm64.sh codex "$PWD/out/agents"
# Or, after preparing the Grok checkout and toolchain
bash tools/agents/build-arm64.sh grok "$PWD/out/agents"
```

Each invocation uses the submodule revision recorded by Orion and runs Cargo with `--locked` and the default feature set. The output goes into a new directory. `ORION_AGENT_BUILD_CACHE` overrides the build cache and `CARGO_BUILD_JOBS` overrides the three-worker default. The Codex QA profile uses release optimization level 1, 32 codegen units and LTO disabled. The Grok QA profile uses Cargo's dev profile with debug symbols disabled. Both builds strip symbols and link with LLD. On Noble the script supplies the target-prefixed LLD name expected by cross-GCC in its private build cache.

**Codex.** The helper calls the pinned upstream packaging code to fetch and verify OpenAI's ARM64 V8 152.2.0 static archive and matching generated Rust binding. It fetches the exact `rusty_v8` Rust source commit from `Cargo.lock` and supplies it to Cargo as a directory source. The code-mode host links the verified engine archive. Codex embeds the SHA-256 of its locally compiled bubblewrap helper. Keep `bin/codex` and `bin/codex-code-mode-host` together, with `codex-resources/bwrap` under the same output root. The CLI can start and display the chat prompt even when the companion needed for file tools is missing. [Upstream packaging layout](../../upstream/codex/scripts/codex_package/layout.py) · [Upstream V8 build inputs](../../upstream/codex/third_party/v8/README.md)

The 0.172.0 release tag's lockfile still lists 174 local workspace packages at 0.0.0. The script exports the exact Git revision into the build cache, updates those entries to the workspace version in the private copy, and records both lockfile hashes. All dependency lists, external versions, sources and checksums keep their upstream values.

In the ARM64 QA build, the CLI and code-mode host each require `libssl.so.3`, `libcrypto.so.3`, `libgcc_s.so.1`, `libm.so.6`, `libc.so.6` and the GNU loader `ld-linux-aarch64.so.1`. Ubuntu 24.04 ARM64 provides them.

**Grok.** The script selects the host `protoc` explicitly. Override `PROTOC` with an absolute path when using another installed version. The upstream build can also resolve its DotSlash wrapper. The packaged `SOURCE_REV` records xAI's internal source snapshot separately from the public Git commit. Orion launches its source-built terminal and ACP chat with `--no-auto-update --leader-socket /tmp/orion-grok-src.sock` to give the source binary its own leader process. [Upstream source-build instructions](../../upstream/grok-build/README.md)

Inspect `build-info.txt` for the source revision, toolchain, lockfile hashes, and the ELF machine and shared libraries of each executable. Copy the completed output directory to a private location in the guest and run these commands **inside that directory**. The help and version checks work without signing into a provider.

```bash
sha256sum --check SHA256SUMS
./bin/codex --version     # or ./bin/grok --version
./bin/codex app-server --help   # or ./bin/grok agent stdio --help
./bin/codex-code-mode-host --help   # Codex only
```

Run the tools from this directory to keep the official provider installations available. The version and help commands verify startup and command discovery. Provider authentication, model responses and kernel sandbox features require separate runtime checks.

## Third-party material

The script copies the public source trees' license and notice files into `notices/`, preserving their paths. These include Codex's root LICENSE and NOTICE, its bubblewrap COPYING and LICENSE, and Grok's root LICENSE, THIRD-PARTY-NOTICES, tool-port notices, vendored notices and bundled font license. Keep these files with local build artifacts. Public redistribution also requires the notices and other obligations for the dependencies and any additional runtime assets actually distributed. [Codex notices](../../upstream/codex/NOTICE) · [Grok notices](../../upstream/grok-build/THIRD-PARTY-NOTICES)

For Codex, `notices/CARGO-NOTICES.zip` indexes the Cargo packages compiled for all three executables, including host-side build dependencies. Its `INDEX.json` maps each package to its declared license and available license texts. `notices/V8-NOTICES.zip` preserves the engine root and third-party notice files from the V8 Git revision selected by the pinned Rust binding. Its embedded inventory lists each original path and Git blob ID. `SHA256SUMS` covers all three executables and both notice archives. [V8 engine source](https://github.com/denoland/v8/tree/c4ca1eccb90c5464d826b7713dc27178a53b0cfe)
