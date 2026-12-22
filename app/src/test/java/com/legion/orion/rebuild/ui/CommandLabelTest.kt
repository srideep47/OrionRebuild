package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandLabelTest {
    @Test fun namesTheCommandInsideTheShell() {
        assertEquals("orionctl doctor", commandLabel("/bin/bash -lc 'orionctl doctor'"))
        assertEquals("python3 - <<'PY'", commandLabel("/bin/bash -lc \"python3 - <<'PY'\nprint(1)\nPY\"'x'"))
        assertEquals("cat > a.py", commandLabel("bash -c \"set -C\ncat > a.py\""))
    }

    @Test fun leavesAnythingElseAsItIs() {
        for (raw in listOf("git status", "/bin/bash script.sh", "/bin/bash -lc 'a' && rm b", "")) assertEquals(raw, commandLabel(raw))
    }

    @Test fun oneScopeIsSaidOnce() {
        assertEquals("Deny once", PermissionOption("decline", "Deny", "reject_once").reviewLabel())
        assertEquals("Allow once · This folder", PermissionOption("a", "This folder", "allow_once").reviewLabel())
    }
}
