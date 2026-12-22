package com.legion.orion.rebuild.runtime

import com.legion.orion.rebuild.ui.Agent

object AgentInstaller {
    fun probe(agent: Agent): List<String> = if (agent == Agent.Grok) {
        listOf("/bin/bash", "-c", verifyVersion(agent))
    } else versionCommand(agent)

    private fun versionCommand(agent: Agent): List<String> =
        listOf("/usr/bin/timeout", "--kill-after=4s", "20s", agent.binary, "--version")

    fun command(agent: Agent, update: Boolean = false): List<String> {
        val installation = when (agent) {
            Agent.Claude -> claude(update)
            Agent.Grok -> "export GROK_CHANNEL=stable\n" + providerScript("https://x.ai/cli/install.sh")
            Agent.Antigravity -> providerScript("https://antigravity.google/cli/install.sh")
            Agent.Codex -> npm("@openai/codex")
        }
        val script = """
            set -euo pipefail
            umask 077
            export CI=1 NO_COLOR=1
            mkdir -p "${'$'}HOME/.local/bin"
            exec 9>"${'$'}HOME/.local/orion-agent-install.lock"
            flock -w 60 9
            work="$(mktemp -d)"
            trap 'rm -rf -- "${'$'}work"' EXIT
            cd "${'$'}work"
            printf 'Fetching official %s installer or package\n' '${agent.label}'
            $installation
            printf '\nChecking the installed executable\n'
            ${verifyVersion(agent)}
        """.trimIndent()
        return listOf("/usr/bin/timeout", "--kill-after=15s", "12m", "/bin/bash", "-c", script)
    }

    private fun verifyVersion(agent: Agent): String {
        val command = versionCommand(agent).joinToString(" ")
        if (agent != Agent.Grok) return command
        return """
            version="$($command)" || exit ${'$'}?
            case "${'$'}version" in
                'grok 0.'*|'grok 1.'*) printf '%s\n' "${'$'}version" ;;
                *) printf '%s\n' 'Orion needs the original Grok Build stable CLI.' >&2; exit 1 ;;
            esac
        """.trimIndent()
    }

    private fun providerScript(url: String) = """
        curl --fail --show-error --silent --location --proto '=https' --retry 2 --connect-timeout 20 --max-time 90 -o install.sh '$url'
        printf 'Running the provider installer\n'
        /bin/bash install.sh
    """.trimIndent()

    private fun claude(update: Boolean): String {
        // The package's own script hard links its program into place. PRoot only imitates hard links and can
        // lose the file, so the script is skipped and the launcher points at the program instead.
        val packageName = "@anthropic-ai/claude-code"
        val install = npm("$packageName@latest", "--include=optional --ignore-scripts --fetch-timeout=480000") + "\n" + """
            modules="${'$'}HOME/.local/lib/node_modules/@anthropic-ai"
            native="$(find "${'$'}modules" -path '*/claude-code-linux-arm64/claude' -type f -print -quit)"
            if [ -z "${'$'}native" ]; then
                printf '%s\n' 'The Claude Code download has no ARM64 program. Try again.' >&2
                exit 1
            fi
            chmod 755 "${'$'}native"
            ln -sfnr "${'$'}native" "${'$'}modules/claude-code/bin/claude.exe"
        """.trimIndent()
        if (!update) return install
        return """
            native_launcher="${'$'}HOME/.local/bin/claude"
            case "$(readlink -f -- "${'$'}native_launcher" || true)" in
                "${'$'}HOME"/.local/share/claude/versions/*) "${'$'}native_launcher" update ;;
                *) $install ;;
            esac
        """.trimIndent()
    }

    private fun npm(name: String, options: String = "") = """
        node_dir="${'$'}HOME/.local/node"
        if ! timeout 10 "${'$'}node_dir/bin/node" --version >/dev/null 2>&1; then
            printf 'Downloading the shared Node.js ARM64 runtime\n'
            release='https://nodejs.org/dist/latest-v24.x'
            curl --fail --show-error --silent --location --proto '=https' --retry 2 --connect-timeout 20 --max-time 90 -o SHASUMS256.txt "${'$'}release/SHASUMS256.txt"
            grep -E '^[0-9a-f]{64}  node-v24\.[0-9]+\.[0-9]+-linux-arm64\.tar\.gz$' SHASUMS256.txt > node.sha256
            read -r digest archive < node.sha256
            curl --fail --show-error --location --progress-bar --proto '=https' --retry 2 --connect-timeout 20 --max-time 480 -o "${'$'}archive" "${'$'}release/${'$'}archive"
            sha256sum -c node.sha256
            staging="$(mktemp -d "${'$'}HOME/.local/node-install.XXXXXX")"
            trap 'rm -rf -- "${'$'}work" "${'$'}staging"' EXIT
            printf 'Extracting and verifying Node.js\n'
            tar -xzf "${'$'}archive" --strip-components=1 -C "${'$'}staging"
            timeout 10 "${'$'}staging/bin/node" --version
            if [ -e "${'$'}node_dir" ] || [ -L "${'$'}node_dir" ]; then
                backup="${'$'}HOME/.local/node.previous.${'$'}{staging##*.}"
                mv -T "${'$'}node_dir" "${'$'}backup"
                mv -T "${'$'}staging" "${'$'}node_dir" || { mv -T "${'$'}backup" "${'$'}node_dir"; exit 1; }
                rm -rf -- "${'$'}backup"
            else
                mv -T "${'$'}staging" "${'$'}node_dir"
            fi
        fi
        export PATH="${'$'}node_dir/bin:${'$'}PATH"
        printf 'Installing %s and its dependencies\n' '$name'
        npm install --global --prefix "${'$'}HOME/.local" --no-audit --no-fund --fetch-retries=2 $options '$name'
    """.trimIndent()
}
