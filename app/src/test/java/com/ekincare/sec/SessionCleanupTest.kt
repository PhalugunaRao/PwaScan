package com.ekincare.sec

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SessionCleanupTest {
    private fun dirs(): Pair<File, File> {
        val data = Files.createTempDirectory("data").toFile()
        val cache = File(data, "cache").apply { mkdirs(); resolve("page").writeText("x") }
        File(data, "app_webview/Default").apply { mkdirs(); resolve("Cookies").writeText("session") }
        File(data, "shared_prefs").apply { mkdirs(); resolve("prefs.xml").writeText("keep") }
        return data to cache
    }

    @Test fun interruptedWipeIsFinishedOnNextLaunch() {
        val (data, cache) = dirs()
        File(data, "kc_incident").createNewFile()
        EnvGuard.finishPendingCleanup(data, cache)
        assertFalse(File(data, "app_webview").exists())
        assertFalse(cache.exists())
        assertFalse("marker cleared after a full wipe", File(data, "kc_incident").exists())
        assertTrue("other app data kept", File(data, "shared_prefs/prefs.xml").exists())
    }

    @Test fun noIncidentLeavesSessionAlone() {
        val (data, cache) = dirs()
        EnvGuard.finishPendingCleanup(data, cache)
        assertTrue(File(data, "app_webview/Default/Cookies").exists())
        assertTrue(cache.exists())
    }
}
