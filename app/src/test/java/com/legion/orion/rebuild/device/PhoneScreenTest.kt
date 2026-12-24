package com.legion.orion.rebuild.device

import org.junit.Assert.*
import org.junit.Test

class PhoneScreenTest {
    private fun node(handle: String, vararg children: PhoneNode<String>, text: String = "", description: String = "", name: String = "", clickable: Boolean = false,
                     editable: Boolean = false, scrollable: Boolean = false, password: Boolean = false, checked: Boolean? = null, enabled: Boolean = true) =
        PhoneNode(handle, "", text, description, name, clickable, editable, scrollable, password, checked, enabled, children.toList())

    @Test fun `a row reads as one button with its words`() {
        val r = PhoneScreen.read(node("root", node("row", node("a", text = "Wi-Fi"), node("b", text = "Home network"), clickable = true)))
        assertEquals(listOf("e1 button \"Wi-Fi, Home network\""), r.lines)
        assertEquals("row", r.find("e1")!!.handle)
        assertEquals("row", r.find("wi-fi, home network")!!.handle)
    }

    @Test fun `a button inside a row stays its own target`() {
        val r = PhoneScreen.read(node("root", node("row", node("t", text = "Alarm"), node("sw", description = "Repeat", clickable = true, checked = false), clickable = true)))
        assertEquals(listOf("e1 button \"Alarm\"", "e2 switch \"Repeat\" (not on)"), r.lines)
    }

    @Test fun `passwords are never read`() {
        val r = PhoneScreen.read(node("root", node("p", text = "hunter2", description = "hunter2", editable = true, password = true)))
        assertFalse(r.lines.joinToString().contains("hunter2"))
        assertTrue(r.targets.single().password)
        val plain = PhoneScreen.read(node("root", node("p", text = "hunter2", password = true)))
        assertEquals(emptyList<String>(), plain.lines)
        val nested = PhoneScreen.read(node("root", node("row", node("p", text = "hunter2", password = true), clickable = true, name = "app:id/unlock")))
        assertEquals("e1 button \"unlock\"", nested.lines.single())
    }

    @Test fun `one time codes are hidden and ordinary numbers stay`() {
        val r = PhoneScreen.read(node("root", node("a", text = "Your OTP is 482 913"), node("b", text = "Order 48291 arrives Monday")))
        assertEquals(listOf("Your OTP is [code hidden]", "Order 48291 arrives Monday"), r.lines)
    }

    @Test fun `two equal labels need a reference`() {
        val r = PhoneScreen.read(node("root", node("a", text = "Open", clickable = true), node("b", text = "Open", clickable = true)))
        assertNull(r.find("Open"))
        assertEquals("b", r.find("e2")!!.handle)
    }

    @Test fun `icons use the developer's name and long screens are cut`() {
        assertEquals("e1 button \"send message\"", PhoneScreen.read(node("root", node("a", name = "com.app:id/sendMessage", clickable = true))).lines.single())
        val many = PhoneScreen.read(node("root", *Array(400) { node("n$it", text = "Item $it", clickable = true) }))
        assertTrue(many.cut)
        assertEquals(160, many.targets.size)
    }

    @Test fun `payments passwords and permission screens stay closed`() {
        listOf("android" to "Android System", "com.android.systemui" to "System UI", "com.phonepe.app" to "PhonePe", "com.sbi.lotusintouch" to "YONO SBI Bank", "com.android.permissioncontroller" to "Permissions",
            "com.miui.securitycenter" to "Security", "com.x8bit.bitwarden" to "Bitwarden", "com.acme.mbanking" to "Acme", "com.legion.orion.rebuild" to "Orion")
            .forEach { (id, label) -> assertNotNull(id, PhoneRules.closed(id, label)) }
        listOf("com.android.chrome" to "Chrome", "com.whatsapp" to "WhatsApp", "com.google.android.calendar" to "Calendar", "com.miui.notes" to "Notes")
            .forEach { (id, label) -> assertNull(id, PhoneRules.closed(id, label)) }
    }

    @Test fun `sending deleting and unnamed buttons need a yes`() {
        assertTrue(PhoneRules.needsYes("com.whatsapp", "Send", ""))
        assertTrue(PhoneRules.needsYes("com.whatsapp", "", "send button"))
        assertTrue(PhoneRules.needsYes("com.x", "", ""))
        assertTrue(PhoneRules.needsYes("com.android.settings", "Display", ""))
        assertTrue(PhoneRules.needsYes("com.x", "Voice call", ""))
        assertFalse(PhoneRules.needsYes("com.whatsapp", "Search", ""))
        assertFalse(PhoneRules.needsYes("com.google.android.calendar", "Next month", ""))
        assertTrue(PhoneRules.enterNeedsYes("Message", "entry"))
        assertFalse(PhoneRules.enterNeedsYes("Search or type URL", "url bar"))
    }
}
