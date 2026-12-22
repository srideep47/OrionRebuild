package com.legion.orion.rebuild.runtime

import java.io.File
import javax.crypto.KeyGenerator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecretBoxTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val box = SecretBox { key }

    @Test fun freshNonceAndBoundPurpose() {
        val sealed = box.seal("a", "secret")
        assertNotEquals(sealed, box.seal("a", "secret"))
        assertEquals("secret", box.open("a", sealed))
        assertThrows(Exception::class.java) { box.open("b", sealed) }
    }

    @Test fun migrationAndFailedKeyRecoveryDoNotDestroyAccounts() {
        val file = File(tmp.newFolder("git-accounts"), "accounts.json")
        val old = JSONObject().put("id", "test").put("secret", "sample-token")
        file.writeText(JSONArray().put(old).toString())
        assertEquals("sample-token", GitAccountStore(tmp.root, box).list().single().secret)
        val migrated = file.readText()
        assertFalse(migrated.contains("sample-token"))
        val wrong = GitAccountStore(tmp.root, SecretBox { KeyGenerator.getInstance("AES").generateKey() })
        assertThrows(Exception::class.java) { wrong.remove("test") }
        assertEquals(migrated, file.readText())
        assertEquals("sample-token", GitAccountStore(tmp.root, box).list().single().secret)
    }
}
