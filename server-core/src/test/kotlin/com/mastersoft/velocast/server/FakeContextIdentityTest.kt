package com.mastersoft.velocast.server

import android.content.Context
import com.mastersoft.velocast.server.platform.FakeContext
import com.mastersoft.velocast.server.platform.PlatformWorkarounds
import com.mastersoft.velocast.server.platform.ShellIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeContextIdentityTest {

    @Test
    fun defaultsToComAndroidShellAndDerivesUidAwareness() {
        val shell = ShellIdentity(uid = ShellIdentity.SHELL_UID)
        assertEquals("com.android.shell", shell.packageName)
        assertEquals("com.android.shell", shell.opPackageName)
        assertNull(shell.attributionTag)
        assertEquals(0, shell.userId)
        assertTrue(shell.isShellUid)
        assertFalse(shell.isRootUid)

        val root = ShellIdentity(uid = ShellIdentity.ROOT_UID)
        assertEquals("com.android.shell", root.packageName)
        assertEquals(0, root.userId)
        assertFalse(root.isShellUid)
        assertTrue(root.isRootUid)

        val secondaryUserShell = ShellIdentity(
            uid = 10 * ShellIdentity.PER_USER_RANGE + ShellIdentity.SHELL_UID,
            attributionTag = "clipboard"
        )
        assertEquals(10, secondaryUserShell.userId)
        assertTrue(secondaryUserShell.isShellUid)
        assertFalse(secondaryUserShell.isRootUid)
        assertEquals("clipboard", secondaryUserShell.attributionTag)

        val regularApp = ShellIdentity(uid = 10_234)
        assertEquals(0, regularApp.userId)
        assertFalse(regularApp.isShellUid)
        assertFalse(regularApp.isRootUid)
    }

    @Test
    fun fakeContextReturnsSafeDefaultsWithNullBaseContext() {
        val context = FakeContext(
            uidProvider = { ShellIdentity.SHELL_UID },
            attachedBaseContext = null
        )
        assertEquals(Context.DEVICE_ID_DEFAULT, context.deviceId)
        assertEquals(0, context.deviceId)
        assertEquals(ShellIdentity.DEFAULT_PACKAGE_NAME, context.getBasePackageName())
        assertEquals(ShellIdentity.DEFAULT_PACKAGE_NAME, context.packageName)
        assertEquals(ShellIdentity.DEFAULT_PACKAGE_NAME, context.opPackageName)
        assertEquals(0, context.getUserId())
        assertNull(context.params)
        assertNull(context.getSystemService("audio"))
    }

    @Test
    fun fakeContextSupportsCustomPackageNameAndAttributionTag() {
        val context = FakeContext(
            uidProvider = { ShellIdentity.SHELL_UID },
            requestedPackageName = "shell",
            requestedAttributionTag = "audio",
            attachedBaseContext = null
        )
        assertEquals("shell", context.getBasePackageName())
        assertEquals("shell", context.packageName)
        assertEquals("audio", context.attributionTag)
        assertEquals(0, context.deviceId)
    }

    @Test
    fun platformWorkaroundsBootstrapIsSafeNoOpOnJvm() {
        assertNull(PlatformWorkarounds.bootstrapActivityThread())
        assertNull(PlatformWorkarounds.systemContextOrNull())
    }
}
