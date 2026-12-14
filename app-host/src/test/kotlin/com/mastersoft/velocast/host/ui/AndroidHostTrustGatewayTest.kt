package com.mastersoft.velocast.host.ui

import com.mastersoft.velocast.host.FakeGuideIntentFactory
import com.mastersoft.velocast.host.FakeRegressionNotifier
import com.mastersoft.velocast.host.FakeServerStatusClient
import com.mastersoft.velocast.host.FakeSettingsReader
import com.mastersoft.velocast.host.HostPreferences
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import com.mastersoft.velocast.host.ui.viewmodel.AndroidHostTrustAndDiagnosticsGateway
import com.mastersoft.velocast.launcher.shizuku.ShizukuFacade
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.launcher.shizuku.UserServiceBindingHandle
import com.mastersoft.velocast.launcher.shizuku.UserServiceConnectionListener
import com.mastersoft.velocast.protocol.EncryptedFileKeyStore
import com.mastersoft.velocast.protocol.JvmAesGcmEnvelopeCipher
import com.mastersoft.velocast.protocol.ProtocolV2
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidHostTrustGatewayTest {

    @Test
    fun `revokePairedViewer stops active server via status client and sets accessRevoked`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val prefs = HostPreferences(context).apply {
                clearAll()
                pairedViewerName = "Pixel 9"
                pairedAtEpochMs = 123_456L
            }
            assertFalse(prefs.accessRevoked)

            val secretDir = Files.createTempDirectory("velocast-trust-revoke-test")
            val masterKey = ByteArray(ProtocolV2.SECRET_SIZE) { (0x30 + it).toByte() }
            val secretStore = EncryptedFileKeyStore(secretDir, JvmAesGcmEnvelopeCipher(masterKey))
            secretStore.putSecret(
                HostSecretStore.PAIRING_SECRET_ALIAS,
                ByteArray(ProtocolV2.SECRET_SIZE) { 0x5A }
            )

            val statusClient = FakeServerStatusClient()
            val reader = FakeSettingsReader().apply { configureAllReady() }
            val repository = HostStatusRepository(
                engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
                settingsReader = reader,
                serverStatusClient = statusClient,
                statusStore = InMemoryHostStatusStore(),
                regressionNotifier = FakeRegressionNotifier(),
                ioDispatcher = Dispatchers.Unconfined
            )
            repository.updateConfig(port = 27189, method = HostLaunchMethod.ADB_WIFI)

            val shizukuLauncher = ShizukuLauncher(
                facade = NoOpShizukuFacade(),
                hostPackageName = context.packageName,
                versionCode = 1
            )
            val gateway = AndroidHostTrustAndDiagnosticsGateway(
                context = context,
                repository = repository,
                shizukuLauncher = shizukuLauncher,
                prefs = prefs,
                serverStatusClient = statusClient,
                secretStoreProvider = { secretStore }
            )

            val result = gateway.revokePairedViewer()
            assertTrue("Expected revokePairedViewer to succeed", result.isSuccess)
            assertTrue("accessRevoked must be persisted after revoke", prefs.accessRevoked)
            assertNull(prefs.pairedViewerName)
            assertNull(prefs.pairedAtEpochMs)
            assertFalse(secretStore.hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS))
            assertEquals(listOf(27189), statusClient.stopRequestedPorts)
            assertFalse(repository.status.value.hasPairedViewer)
        }

    private class NoOpShizukuFacade : ShizukuFacade {
        override fun isInstalled(): Boolean = false

        override fun pingBinder(): Boolean = false

        override fun isPreV11(): Boolean = false

        override fun isPermissionGranted(): Boolean = false

        override fun requestPermission(requestCode: Int) = Unit

        override fun addBinderReceivedListenerSticky(listener: () -> Unit): AutoCloseable =
            AutoCloseable {}

        override fun addBinderDeadListener(listener: () -> Unit): AutoCloseable = AutoCloseable {}

        override fun addRequestPermissionResultListener(
            listener: (requestCode: Int, granted: Boolean) -> Unit
        ): AutoCloseable = AutoCloseable {}

        override fun bindUserService(
            packageName: String,
            className: String,
            tag: String,
            processNameSuffix: String,
            versionCode: Int,
            debuggable: Boolean,
            daemon: Boolean,
            listener: UserServiceConnectionListener
        ): UserServiceBindingHandle = object : UserServiceBindingHandle {
            override fun unbind(remove: Boolean) = Unit
        }
    }
}
