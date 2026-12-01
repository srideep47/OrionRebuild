#!/usr/bin/env bash
# Cross-build a source CLI for Orion's Ubuntu guest using a Linux host.
set -euo pipefail

case "${1:-}" in
    codex) source_path=upstream/codex; toolchain=1.99.1 ;;
    grok)  source_path=upstream/grok-build; toolchain=1.94.0 ;;
    *) echo "Usage: bash tools/agents/build-arm64.sh codex|grok OUTPUT_DIRECTORY" >&2; exit 2 ;;
esac
agent=$1
output_root=$(realpath -m "${2:?Specify an output directory for the build}")
here=$(cd -- "$(dirname -- "$0")" && pwd)
repo=$(git -C "$here" rev-parse --show-toplevel)
src="$repo/$source_path"
revision=$(git -C "$repo" rev-parse ":$source_path")
if [[ $(git -C "$src" rev-parse HEAD) != "$revision" ]]; then
    echo "Initialize the pinned $source_path submodule using the command in README.md." >&2
    exit 1
fi
target=aarch64-unknown-linux-gnu
cache=$(realpath -m "${ORION_AGENT_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/orion-agent-builds}")
if ! command -v aarch64-linux-gnu-ld.lld >/dev/null; then
    mkdir -p "$cache/linker-bin"
    if [[ ! -x "$cache/linker-bin/aarch64-linux-gnu-ld.lld" ]]; then
        lld=$(command -v ld.lld)
        ln -s "$lld" "$cache/linker-bin/aarch64-linux-gnu-ld.lld"
    fi
    export PATH="$cache/linker-bin:$PATH"
fi
export CARGO_TARGET_DIR="$cache/$agent/target"
export CARGO_BUILD_JOBS=${CARGO_BUILD_JOBS:-3} CARGO_INCREMENTAL=0
export RUSTUP_TOOLCHAIN="$toolchain" CARGO_NET_GIT_FETCH_WITH_CLI=true
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_LINKER=aarch64-linux-gnu-gcc
export CC_aarch64_unknown_linux_gnu=aarch64-linux-gnu-gcc
export CXX_aarch64_unknown_linux_gnu=aarch64-linux-gnu-g++
export AR_aarch64_unknown_linux_gnu=aarch64-linux-gnu-ar
export PKG_CONFIG_ALLOW_CROSS_aarch64_unknown_linux_gnu=1
export PKG_CONFIG_LIBDIR_aarch64_unknown_linux_gnu=/usr/lib/aarch64-linux-gnu/pkgconfig:/usr/aarch64-linux-gnu/lib/pkgconfig:/usr/share/pkgconfig
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_RUSTFLAGS="-C link-arg=-fuse-ld=lld"
if [[ $(rustc --version | cut -d' ' -f2) != "$toolchain" ]]; then
    echo "Use the rustup toolchain $toolchain for $agent." >&2
    exit 1
fi
std_dir=$(rustc --target "$target" --print target-libdir)
compgen -G "$std_dir/libstd-*.rlib" >/dev/null || { echo "Install $target for Rust $toolchain." >&2; exit 1; }

if [[ $agent == codex ]]; then
    llvm_bin=$(dirname "$(realpath "$(command -v ld.lld)")")
    export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_RUSTFLAGS="-C link-arg=-fuse-ld=lld -C link-arg=-B$llvm_bin"
    v8_dir="$cache/codex/$revision/v8"
    python3 "$here/codex-v8.py" "$src" "$v8_dir"
    # This release tag updated its workspace version and left 174 local lock entries at 0.0.0.
    # Build the pinned source in a cache so the upstream submodule and its lockfile stay pristine.
    build_src="$cache/codex/$revision/source"
    (
        flock --exclusive 9
        if [[ ! -d "$build_src" ]]; then
            temp_src=$(mktemp -d "$cache/codex/$revision/source.XXXXXX")
            git -C "$src" archive "$revision" | tar -x -C "$temp_src"
            python3 "$here/codex-release-lock.py" "$temp_src/codex-rs/Cargo.lock"
            mv -T "$temp_src" "$build_src"
        fi
    ) 9>"$cache/codex/$revision/source.lock"
    cd "$build_src/codex-rs"
    config="$v8_dir/cargo-source.toml"
    v8_assets="$v8_dir/rusty-v8-152.2.0-$target"
    export RUSTY_V8_ARCHIVE="$v8_assets/librusty_v8_ptrcomp_sandbox_release_$target.a.gz"
    export RUSTY_V8_SRC_BINDING_PATH="$v8_assets/src_binding_ptrcomp_sandbox_release_$target.rs"
    export STABLE_GIT_COMMIT="$revision"
    export CARGO_PROFILE_RELEASE_DEBUG=0 CARGO_PROFILE_RELEASE_STRIP=symbols
    export CARGO_PROFILE_RELEASE_LTO=false CARGO_PROFILE_RELEASE_CODEGEN_UNITS=32 CARGO_PROFILE_RELEASE_OPT_LEVEL=1
    flags=(--config "$config" --locked --release --target "$target")
    cargo build "${flags[@]}" -p codex-bwrap --bin bwrap
    bwrap="$CARGO_TARGET_DIR/$target/release/bwrap"
    CODEX_BWRAP_SHA256=$(sha256sum "$bwrap" | cut -d' ' -f1)
    export CODEX_BWRAP_SHA256
    dependency_notices=$(mktemp "$v8_dir/cargo-notices.XXXXXX.zip")
    cargo build "${flags[@]}" --message-format=json-render-diagnostics \
        -p codex-cli --bin codex -p codex-code-mode-host --bin codex-code-mode-host -p codex-bwrap --bin bwrap |
        python3 "$here/codex-cargo-notices.py" "$build_src" "$dependency_notices"
    binary="$CARGO_TARGET_DIR/$target/release/codex"
else
    cd "$src"
    export PROTOC=${PROTOC:-$(command -v protoc)}
    export BINDGEN_EXTRA_CLANG_ARGS_aarch64_unknown_linux_gnu="--target=aarch64-linux-gnu -I/usr/aarch64-linux-gnu/include"
    export RUSTFLAGS="-C target-cpu=generic -C force-unwind-tables=yes -C link-arg=-fuse-ld=lld"
    export CARGO_PROFILE_DEV_DEBUG=0 CARGO_PROFILE_DEV_STRIP=symbols
    cargo build --locked --target "$target" -p xai-grok-pager-bin
    binary="$CARGO_TARGET_DIR/$target/debug/xai-grok-pager"
fi

mkdir -p "$output_root"
output=$(mktemp -d "$output_root/$agent-${revision:0:12}.XXXXXX")
install -Dm755 "$binary" "$output/bin/$agent"
if [[ $agent == codex ]]; then
    install -Dm755 "$CARGO_TARGET_DIR/$target/release/codex-code-mode-host" "$output/bin/codex-code-mode-host"
    install -Dm755 "$bwrap" "$output/codex-resources/bwrap"
    mkdir -p "$output/notices"
    mv -- "$dependency_notices" "$output/notices/CARGO-NOTICES.zip"
    chmod 644 "$output/notices/CARGO-NOTICES.zip"
    install -Dm644 "$here/notices/v8-c4ca1ecc-notices.zip" "$output/notices/V8-NOTICES.zip"
    # Preserve the pinned Rust binding crate's notices alongside the Codex source notices.
    (cd "$v8_dir/vendor/v8" && find . -maxdepth 1 -type f \( -iname 'license*' -o -iname 'notice*' \) \
        -exec install -Dt "$output/notices/rusty_v8" -m644 {} +)
else
    install -m644 "$src/SOURCE_REV" "$output/"
fi
(
    cd "$src"
    git ls-files -z | while IFS= read -r -d '' path; do
        case "${path,,}" in
            license|license.*|notice|notice.*|third-party-notices|*/license|*/license.*|*/copying|*/notice|*/notice.*|*/third_party_notices*|*/third-party-notices*|*-license.txt|third_party/voice/licenses/*)
                install -Dm644 "$path" "$output/notices/$path" ;;
        esac
    done
)
{
    git -C "$repo" config -f .gitmodules --get "submodule.$source_path.url"
    printf 'Git revision %s\nTarget %s\n' "$revision" "$target"
    git -C "$src" status --short --untracked-files=no
    rustc --version
    cargo --version
    if [[ $agent == codex ]]; then git -C "$src" show "$revision:codex-rs/Cargo.lock" | sha256sum | sed 's/  -$/  upstream-Cargo.lock/'; fi
    sha256sum Cargo.lock
    executables=("$output"/bin/*)
    if [[ $agent == codex ]]; then executables+=("$output/codex-resources/bwrap"); fi
    for executable in "${executables[@]}"; do
        printf '\n%s\n' "${executable#"$output/"}"
        readelf -h "$executable" | grep 'Machine:'
        readelf -d "$executable" | sed -n '/(NEEDED)/p'
    done
} > "$output/build-info.txt"
(
    cd "$output"
    sha256sum bin/*
    if [[ $agent == codex ]]; then sha256sum codex-resources/bwrap notices/{CARGO,V8}-NOTICES.zip; fi
) > "$output/SHA256SUMS"
printf 'Built %s\n' "$output"
