package com.keyvee.pianocoach.lab

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LabStorageTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `sanitizes session ids without allowing path traversal`() {
        assertEquals("lab-2026_12_06-001", LabStorage.safeSessionId("lab-2026/12/06-001"))
        assertEquals("__escape", LabStorage.safeSessionId("../escape"))
        assertEquals("session", LabStorage.safeSessionId("..."))
        assertEquals("normal_session", LabStorage.safeSessionId(" normal_session "))
    }

    @Test
    fun `session directories stay under cache lab root`() {
        val cache = temporaryFolder.newFolder("cache")
        val session = LabStorage.sessionDir(cache, "session-1")
        val safeSession = LabStorage.sessionDir(cache, "../../outside")

        assertEquals(
            File(cache, "lab/session-1").canonicalFile,
            session.canonicalFile
        )
        assertEquals(
            LabStorage.labRoot(cache).canonicalFile,
            safeSession.canonicalFile.parentFile
        )
        assertFalse(File(cache.parentFile, "outside").exists())
    }
}
