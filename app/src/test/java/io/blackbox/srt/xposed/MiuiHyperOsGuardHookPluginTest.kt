package io.blackbox.srt.xposed

import io.blackbox.srt.xposed.plugins.MiuiGuardMatchHelper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiuiHyperOsGuardHookPluginTest {

    private class FakeGreezeRunningProcess(
        @Suppress("unused") val uid: Int,
        @Suppress("unused") val pid: Int,
        @Suppress("unused") val processName: String,
        @Suppress("unused") val pkgList: Array<String>
    )

    private class FakeAurogonAppInfo(
        @Suppress("unused") val mUid: Int,
        @Suppress("unused") val mPackageName: String
    )

    private class FakeProcessRecord(
        @Suppress("unused") val uid: Int,
        @Suppress("unused") val processName: String
    )

    private class FakeWindowProcessController(
        @Suppress("unused") val mOwner: Any
    )

    private val targetPackages = setOf("io.blackbox.srt", "io.blackbox.srt.debug")
    private val uidLookup: (Int) -> Array<String>? = { uid ->
        when (uid) {
            10299 -> arrayOf("io.blackbox.srt")
            1010299 -> arrayOf("io.blackbox.srt.debug")
            10301 -> arrayOf("com.other.app")
            else -> null
        }
    }

    @Test
    fun `matches Greeze RunningProcess by pkgList and processName`() {
        val proc = FakeGreezeRunningProcess(
            uid = 10999,
            pid = 4567,
            processName = "io.blackbox.srt:stream",
            pkgList = arrayOf("io.blackbox.srt")
        )
        assertTrue(MiuiGuardMatchHelper.matchesArgs(listOf(proc, 5000L, 1, "LM"), targetPackages))

        val pkgListOnly = FakeGreezeRunningProcess(
            uid = 10999,
            pid = 4568,
            processName = "custom_worker",
            pkgList = arrayOf("com.foo.bar", "io.blackbox.srt.debug")
        )
        assertTrue(MiuiGuardMatchHelper.matchesArgs(listOf(pkgListOnly), targetPackages))
    }

    @Test
    fun `matches AurogonAppInfo and WindowProcessController via nested mOwner`() {
        val aurogon = FakeAurogonAppInfo(mUid = 10299, mPackageName = "io.blackbox.srt")
        assertTrue(MiuiGuardMatchHelper.matchesArgs(listOf(aurogon), targetPackages))

        val wpc = FakeWindowProcessController(
            FakeProcessRecord(uid = 10299, processName = "io.blackbox.srt")
        )
        assertTrue(MiuiGuardMatchHelper.matchesArgs(listOf(wpc, 0, 1), targetPackages))
    }

    @Test
    fun `matches explicit uid arg index without confusing policy or userId ints`() {
        assertTrue(
            MiuiGuardMatchHelper.matchesArgs(
                args = listOf(10299, 8, "IMMOBULUS", false),
                targetPackages = targetPackages,
                uidArgIndices = intArrayOf(0),
                uidPackagesResolver = uidLookup
            )
        )
        assertTrue(
            MiuiGuardMatchHelper.matchesArgs(
                args = listOf(1010299, 0),
                targetPackages = targetPackages,
                uidArgIndices = intArrayOf(0),
                uidPackagesResolver = uidLookup
            )
        )
        // Without uidArgIndices, positional int 10299 is ignored (so userId/policy ints never collide)
        assertFalse(
            MiuiGuardMatchHelper.matchesArgs(
                args = listOf(10299, 0, 1),
                targetPackages = targetPackages,
                uidArgIndices = intArrayOf(),
                uidPackagesResolver = uidLookup
            )
        )
        assertFalse(MiuiGuardMatchHelper.isAppUid(1000))
        assertFalse(MiuiGuardMatchHelper.isAppUid(101000))
        assertTrue(MiuiGuardMatchHelper.isAppUid(1010299))
    }

    @Test
    fun `filterIntArray removes only target entries and never mutates original array`() {
        val original = intArrayOf(10100, 10299, 10301, 1010299)
        val snapshot = original.copyOf()

        val filtered = MiuiGuardMatchHelper.filterIntArray(original) { uid ->
            MiuiGuardMatchHelper.matchesUid(uid, targetPackages, uidLookup)
        }

        assertNotNull(filtered)
        assertArrayEquals(intArrayOf(10100, 10301), filtered)
        assertArrayEquals(snapshot, original)
    }

    @Test
    fun `filterIntArray returns null when no target entries exist and empty when all match`() {
        val unrelated = intArrayOf(10100, 10301)
        assertNull(
            MiuiGuardMatchHelper.filterIntArray(unrelated) { uid ->
                MiuiGuardMatchHelper.matchesUid(uid, targetPackages, uidLookup)
            }
        )

        val allTarget = intArrayOf(10299, 1010299)
        val empty = MiuiGuardMatchHelper.filterIntArray(allTarget) { uid ->
            MiuiGuardMatchHelper.matchesUid(uid, targetPackages, uidLookup)
        }
        assertNotNull(empty)
        assertEquals(0, empty!!.size)
    }

    @Test
    fun `does not match unrelated packages or partial suffix mismatches`() {
        val unrelated = FakeAurogonAppInfo(mUid = 10301, mPackageName = "io.blackbox.srt.other")
        assertFalse(
            MiuiGuardMatchHelper.matchesArgs(
                args = listOf(unrelated),
                targetPackages = targetPackages,
                uidPackagesResolver = uidLookup
            )
        )
    }
}
