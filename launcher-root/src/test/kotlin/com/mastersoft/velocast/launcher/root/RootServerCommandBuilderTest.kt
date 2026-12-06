package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.server.HostServerLaunchConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RootServerCommandBuilderTest {

    @Test
    fun `validateSafePath and buildStartScript accept Android 11+ randomized APK paths`() {
        val apkPath =
            "/data/app/~~M60Bc8M_xH3mtVstHM0Rhg==/com.mastersoft.velocast.host-enMdr6_jzJ8fmbbTwxDftA==/base.apk"

        assertEquals(apkPath, RootServerCommandBuilder.validateSafePath(apkPath))

        val secret = SessionSecrets.generate()
        try {
            val secretHex = RootServerCommandBuilder.toLowerHex(secret)
            val script = RootServerCommandBuilder.buildStartScript(
                target = RootLaunchTarget.InstalledApk(apkPath),
                config = HostServerLaunchConfig(port = 27183),
                secretHex = secretHex
            )
            assertTrue(script.contains("export CLASSPATH='$apkPath'"))
            assertTrue(script.contains("if [ ! -f '$apkPath' ]; then"))
        } finally {
            secret.fill(0)
        }
    }

    @Test
    fun `validateSafePath rejects shell metacharacters, quotes, spaces, and newlines`() {
        val unsafePaths = listOf(
            "/data/app/base.apk;id",
            "/data/app/\$HOME/base.apk",
            "/data/app/'base'.apk",
            "/data/app/\"base\".apk",
            "/data/app/my app/base.apk",
            "/data/app/base.apk\nid",
            "/data/app/base.apk\rid"
        )

        for (unsafe in unsafePaths) {
            assertThrows("Expected rejection for $unsafe", IllegalArgumentException::class.java) {
                RootServerCommandBuilder.validateSafePath(unsafe)
            }
        }
    }
}
