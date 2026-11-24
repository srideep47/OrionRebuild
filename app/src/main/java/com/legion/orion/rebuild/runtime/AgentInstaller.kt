package com.legion.orion.rebuild.runtime

import com.legion.orion.rebuild.ui.Agent

object AgentInstaller {
    fun command(agent: Agent): List<String> {
        val installation = when (agent) {
            Agent.Claude -> providerScript("https://claude.ai/install.sh")
            Agent.Grok -> providerScript("https://x.ai/cli/install.sh")
            Agent.Antigravity -> providerScript("https://antigravity.google/cli/install.sh")
            Agent.Codex -> npm("@openai/codex")
            Agent.Gemini -> npm("@google/gemini-cli")
        }
        val script = """
            set -euo pipefail
            umask 077
            mkdir -p "${'$'}HOME/.local/bin"
            exec 9>"${'$'}HOME/.local/orion-agent-install.lock"
            flock -w 60 9
            work="$(mktemp -d)"
            trap 'rm -rf -- "${'$'}work"' EXIT
            cd "${'$'}work"
            $installation
            printf '\nInstalled version\n'
            ${agent.binary} --version
        """.trimIndent()
        return listOf("/bin/bash", "-c", script)
    }

    private fun providerScript(url: String) = """
        curl --fail --show-error --silent --location --proto '=https' --retry 2 -o install.sh '$url'
        /bin/bash install.sh
    """.trimIndent()

    private fun npm(name: String) = """
        node_dir="${'$'}HOME/.local/node"
        if [ ! -x "${'$'}node_dir/bin/node" ]; then
            release='https://nodejs.org/dist/latest-v24.x'
            curl --fail --show-error --silent --location --proto '=https' --retry 2 -o SHASUMS256.txt "${'$'}release/SHASUMS256.txt"
            grep -E '^[0-9a-f]{64}  node-v24\.[0-9]+\.[0-9]+-linux-arm64\.tar\.gz$' SHASUMS256.txt > node.sha256
            read -r digest archive < node.sha256
            curl --fail --show-error --silent --location --proto '=https' --retry 2 -o "${'$'}archive" "${'$'}release/${'$'}archive"
            sha256sum -c node.sha256
            staging="$(mktemp -d "${'$'}HOME/.local/node-install.XXXXXX")"
            if tar -xzf "${'$'}archive" --strip-components=1 -C "${'$'}staging"; then
                mv -T "${'$'}staging" "${'$'}node_dir"
            else
                rm -rf -- "${'$'}staging"
                exit 1
            fi
        fi
        export PATH="${'$'}node_dir/bin:${'$'}PATH"
        npm install --global --prefix "${'$'}HOME/.local" '$name'
    """.trimIndent()
}
