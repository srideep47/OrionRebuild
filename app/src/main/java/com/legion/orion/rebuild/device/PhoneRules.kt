package com.legion.orion.rebuild.device

import com.legion.orion.rebuild.ui.BrowserRules

/**
 * What Orion may do in other apps. Kept free of Android so every rule can be tested.
 * Payments, passwords and Android's own permission questions are always the owner's.
 */
internal object PhoneRules {
    private val ownerOnly = listOf(
        // Android's own dialogs, the notification shade and quick settings.
        "android", "com.android.systemui",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.lbe.security.miui", "com.android.credentialmanager",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.miui.packageinstaller", "com.miui.securitycenter",
        "com.android.keychain", "com.android.certinstaller", "com.android.vpndialogs", "com.android.biometrics",
        "com.google.android.gms", "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel", "com.phonepe.app",
        "net.one97.paytm", "in.org.npci.upiapp", "com.paypal.android.p2pmobile", "com.agilebits.onepassword", "com.x8bit.bitwarden", "com.lastpass.lpandroid",
        "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.legion.orion",
    )
    private val money = Regex("""(?i)(^|[^a-z])(m?bank(ing)?|upi|wallet|paytm|phonepe|gpay|paypal|venmo|cash ?app|crypto|bitcoin|binance|coinbase|trading|broker|""" +
        """authenticator|password|passwords|1password|bitwarden|lastpass|dashlane|keepass|vault)([^a-z]|$)""")

    /** Null when Orion may ask to use the app, otherwise why it never may. */
    fun closed(packageName: String, label: String): String? = when {
        packageName.startsWith("com.legion.orion") -> "This is Orion itself. Use the other app commands here."
        ownerOnly.any { packageName == it || it != "android" && packageName.startsWith("$it.") } || money.containsMatchIn(packageName.replace('.', ' ')) || money.containsMatchIn(label) ->
            "Only the owner uses this screen: payments, passwords and permission questions are never automated. Tell them what to do there."
        else -> null
    }

    private val careful = Regex("""(?i)\b(call|dial|install|uninstall|update|clear|reset|format|turn off|disable|deactivate|log ?out|sign ?out|block|report|unsubscribe|""" +
        """join|leave|forward|upload|like|follow|unfollow|request|apply|continue with|i agree|yes|ok|okay|save|done|start|stop|emergency)\b""")
    private val settingsApps = setOf("com.android.settings", "com.samsung.android.settings", "com.hihonor.systemmanager")

    /** Presses that send, spend, agree, delete or change something important are the owner's decision each time. */
    fun needsYes(packageName: String, label: String, hint: String): Boolean {
        val words = "$label $hint"
        return packageName in settingsApps || BrowserRules.needsYes("app", words) || careful.containsMatchIn(words) || words.isBlank()
    }

    private val finding = Regex("""(?i)\b(search|find|url|address|filter|query|look up)\b""")
    /** Enter sends in most apps. Only in a search or address field is it harmless. */
    fun enterNeedsYes(label: String, hint: String) = !finding.containsMatchIn("$label $hint")

    private val code = Regex("""(?i)(otp|one[- ]time|verification|security code|passcode|\bpin\b|2fa|login code)""")
    private val digits = Regex("""\b\d(?:[ -]?\d){3,7}\b""")
    /** One-time codes on screen never reach a model. */
    fun hideCodes(line: String) = if (code.containsMatchIn(line)) digits.replace(line, "[code hidden]") else line
}
