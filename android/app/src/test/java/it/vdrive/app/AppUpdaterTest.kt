package it.vdrive.app

import it.vdrive.app.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun versionComesFromTheReleaseTag() {
        assertEquals(120L, AppUpdater.versionOf("app-120"))
        assertNull(AppUpdater.versionOf("120"))
        assertNull(AppUpdater.versionOf("app-beta"))
    }
}
