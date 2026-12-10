package io.blackbox.srt.xposed

import io.blackbox.srt.xposed.plugins.XposedReflectUtils
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XposedReflectUtilsTest {

    private class FakeHansPackage(
        @Suppress("unused") val pkgName: String
    )

    private class FakeServiceRecord(
        @Suppress("unused") val packageName: String
    )

    private class FakeProcessRecord(
        @Suppress("unused") val processName: String
    )

    private val targetPackages = setOf("io.blackbox.srt", "io.blackbox.srt.debug")

    @Test
    fun `extractPackageFromArgs matches OplusHansPackage pkgName field`() {
        assertTrue(
            XposedReflectUtils.extractPackageFromArgs(
                listOf(FakeHansPackage("io.blackbox.srt"), 0, false, ""),
                targetPackages
            )
        )
    }

    @Test
    fun `extractPackageFromArgs matches ServiceRecord packageName field`() {
        assertTrue(
            XposedReflectUtils.extractPackageFromArgs(
                listOf(FakeServiceRecord("io.blackbox.srt.debug"), 123L),
                targetPackages
            )
        )
    }

    @Test
    fun `extractPackageFromArgs matches processName prefix and string arg`() {
        assertTrue(
            XposedReflectUtils.extractPackageFromArgs(
                listOf(10377, FakeProcessRecord("io.blackbox.srt:service")),
                targetPackages
            )
        )
        assertTrue(
            XposedReflectUtils.extractPackageFromArgs(
                listOf(10377, "io.blackbox.srt"),
                targetPackages
            )
        )
    }

    @Test
    fun `does not match unrelated packages or partial suffix mismatches`() {
        assertFalse(
            XposedReflectUtils.extractPackageFromArgs(
                listOf(FakeHansPackage("com.other.app"), FakeProcessRecord("io.blackbox.srt.other")),
                targetPackages
            )
        )
        assertFalse(XposedReflectUtils.matchesPackageOrProcess("io.blackbox.srt.other", targetPackages))
        assertFalse(XposedReflectUtils.matchesPackageOrProcess(null, targetPackages))
    }
}
