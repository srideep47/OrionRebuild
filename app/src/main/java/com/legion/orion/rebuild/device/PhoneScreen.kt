package com.legion.orion.rebuild.device

/** One thing on another app's screen, without Android types so the reading can be tested. */
internal class PhoneNode<T>(
    val handle: T,
    val role: String = "",
    val text: String = "",
    val description: String = "",
    /** The developer's own name for the view, such as "send_button". Often the only hint an icon has. */
    val name: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val password: Boolean = false,
    val checked: Boolean? = null,
    val enabled: Boolean = true,
    val children: List<PhoneNode<T>> = emptyList(),
)

internal class PhoneTarget<T>(val ref: String, val handle: T, val label: String, val role: String, val hint: String, val password: Boolean)

/** What is on the screen as short lines a model can read, and what each reference stands for. */
internal class PhoneReading<T>(val lines: List<String>, val targets: List<PhoneTarget<T>>, val cut: Boolean) {
    fun find(key: String): PhoneTarget<T>? = targets.firstOrNull { it.ref == key }
        ?: targets.filter { it.label.equals(key, true) }.singleOrNull()
}

internal object PhoneScreen {
    private const val MOST_TARGETS = 160
    private const val MOST_LINES = 260

    fun <T> read(root: PhoneNode<T>): PhoneReading<T> {
        val lines = mutableListOf<String>()
        val targets = mutableListOf<PhoneTarget<T>>()
        var cut = false

        /** Words inside a button belong to the button. Things that can be used on their own are left out. */
        fun words(node: PhoneNode<T>): List<String> = own(node) + node.children.filterNot { it.clickable || it.editable }.flatMap(::words)

        fun visit(node: PhoneNode<T>) {
            if (lines.size >= MOST_LINES || targets.size >= MOST_TARGETS) { cut = true; return }
            val usable = node.enabled && (node.clickable || node.editable || node.scrollable)
            if (node.clickable || node.editable) {
                val label = if (node.password) "password" else if (node.editable) node.description.ifBlank { node.name.spaced() }
                    else words(node).distinct().joinToString(", ").ifBlank { node.name.spaced() }.take(140)
                val role = when {
                    node.password -> "password field"
                    node.editable -> "field"
                    node.checked != null -> "switch"
                    else -> node.role.ifBlank { "button" }
                }
                val state = when {
                    !node.enabled -> " (off)"
                    node.checked == true -> " (on)"
                    node.checked == false -> " (not on)"
                    node.editable && !node.password && node.text.isNotBlank() -> " contains \"" + node.text.oneLine(200) + "\""
                    else -> ""
                }
                if (usable) {
                    val ref = "e${targets.size + 1}"
                    targets += PhoneTarget(ref, node.handle, label.oneLine(140), role, node.name.spaced(), node.password)
                    lines += "$ref $role \"${label.oneLine(140)}\"$state"
                } else lines += "$role \"${label.oneLine(140)}\"$state"
                node.children.forEach { child -> onlyUsable(child, ::visit) }
                return
            }
            if (node.scrollable) {
                val ref = "e${targets.size + 1}"
                targets += PhoneTarget(ref, node.handle, "", "list", node.name.spaced(), false)
                lines += "$ref scrollable list"
            } else own(node).distinct().forEach { if (lines.lastOrNull() != it) lines += it }
            node.children.forEach(::visit)
        }
        visit(root)
        return PhoneReading(lines.map(PhoneRules::hideCodes), targets, cut)
    }

    private fun <T> onlyUsable(node: PhoneNode<T>, visit: (PhoneNode<T>) -> Unit) {
        if (node.clickable || node.editable || node.scrollable) visit(node) else node.children.forEach { onlyUsable(it, visit) }
    }

    private fun <T> own(node: PhoneNode<T>): List<String> =
        if (node.password) emptyList() else listOf(node.text, node.description).map { it.oneLine(400) }.filter { it.isNotBlank() }.distinct()

    private fun String.oneLine(most: Int) = replace(Regex("\\s+"), " ").trim().let { if (it.length > most) it.take(most) + "…" else it }
}

/** "btnSendMessage" and "send_message" both read as words. */
internal fun String.spaced() = substringAfterLast('/').replace(Regex("([a-z])([A-Z])"), "$1 $2").replace('_', ' ').replace('-', ' ').lowercase().trim()
