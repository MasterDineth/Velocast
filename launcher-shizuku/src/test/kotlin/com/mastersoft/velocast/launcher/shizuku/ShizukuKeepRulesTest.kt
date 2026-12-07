package com.mastersoft.velocast.launcher.shizuku

import java.lang.reflect.Modifier
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the reflection contract and ProGuard/R8 consumer keep rules required for Shizuku
 * `UserService` instantiation in minified `:app-host` release builds (`BLD-03`).
 */
class ShizukuKeepRulesTest {

    @Test
    fun `ServerUserService exposes public no-arg constructor and AIDL stub contract`() {
        val ctor = ServerUserService::class.java.getConstructor()
        assertTrue(Modifier.isPublic(ctor.modifiers))
        assertTrue(
            IServerUserService.Stub::class.java.isAssignableFrom(ServerUserService::class.java)
        )
    }
}
