package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.update.AppUpdate
import dev.nullsect0r.logbook.core.update.AppUpdate.Candidate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdateTest {
    @Test fun onlyAndroidTagsCount() {
        assertEquals(10203, AppUpdate.versionCode("android-v1.2.3"))
        assertNull(AppUpdate.versionCode("v9.9.9")) // the web app's Docker release
        assertNull(AppUpdate.versionCode("android-v1.2.3-rc.1"))
        assertTrue(AppUpdate.isNewer("android-v1.0.1", 10000))
        assertFalse(AppUpdate.isNewer("android-v1.0.1", 1))
        assertFalse(AppUpdate.isNewer("v2.0.0", 10000))
    }

    @Test fun picksNewestStableAndroidRelease() {
        val r = AppUpdate.pickRelease(listOf(
            Candidate("v3.0.0", false, false),
            Candidate("android-v1.1.0-rc.1", false, true),
            Candidate("android-v1.0.2", false, false),
            Candidate("android-v1.0.10", false, false),
            Candidate("android-v2.0.0", true, false),
        ))
        assertEquals("android-v1.0.10", r?.tag)
        assertEquals("Logbook-1.0.10.apk", AppUpdate.pickApk("android-v1.0.10", listOf("Logbook-1.0.10-arm64-v8a.apk", "Logbook-1.0.10.apk")))
        assertEquals("abc", AppUpdate.sha256For("ABC  Logbook-1.0.10.apk\nffff  other", "Logbook-1.0.10.apk"))
    }
}
