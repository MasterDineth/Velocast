package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import java.io.Closeable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VeloCastDiscoveryAndResolverTest {

    @Test
    fun `discovery updates replace stale endpoints and resolver prefers mDNS over stored IP`() =
        runTest {
            val backend = FakeVeloCastNsdBackend()
            val discovery = VeloCastMdnsDiscovery(backend)
            try {
                discovery.startDiscovery()
                backend.emitResolved(
                    DiscoveredHostServer(
                        serviceName = "VeloCast-dev1",
                        host = "192.168.1.50",
                        port = 27183,
                        record = VeloCastDiscoveryRecord(
                            deviceId = "dev-1",
                            protocolVersion = ProtocolV2.VERSION,
                            launchMethod = "shizuku"
                        )
                    )
                )
                // Device gets a new DHCP IP and ephemeral port: stale entry is replaced.
                backend.emitResolved(
                    DiscoveredHostServer(
                        serviceName = "VeloCast-dev1",
                        host = "192.168.1.99",
                        port = 27999,
                        record = VeloCastDiscoveryRecord(
                            deviceId = "dev-1",
                            protocolVersion = ProtocolV2.VERSION,
                            launchMethod = "shizuku"
                        )
                    )
                )

                val resolver = HostEndpointResolver(discovery, discoveryTimeoutMs = 500L)
                val resolved = resolver.resolve(
                    deviceId = "dev-1",
                    storedAddress = "192.168.1.10",
                    storedPort = 27183
                )
                assertEquals(EndpointSource.MDNS_DISCOVERY, resolved.source)
                assertEquals("192.168.1.99", resolved.host)
                assertEquals(27999, resolved.port)
                assertEquals("shizuku", resolved.record?.launchMethod)
            } finally {
                discovery.close()
            }
        }

    @Test
    fun `resolver falls back to stored IP on discovery timeout and fails when neither exists`() =
        runTest {
            val backend = FakeVeloCastNsdBackend()
            val discovery = VeloCastMdnsDiscovery(backend)
            try {
                val resolver = HostEndpointResolver(discovery, discoveryTimeoutMs = 20L)
                val fallback = resolver.resolve(
                    deviceId = "dev-missing",
                    storedAddress = "192.168.1.42",
                    storedPort = 27188
                )
                assertEquals(EndpointSource.STORED_ADDRESS, fallback.source)
                assertEquals("192.168.1.42", fallback.host)
                assertEquals(27188, fallback.port)
                assertNull(fallback.record)

                try {
                    resolver.resolve(deviceId = "dev-missing", storedAddress = null)
                    fail("Expected SessionErrorException")
                } catch (e: SessionErrorException) {
                    assertEquals(ErrorCode.SERVER_START_FAILED, e.error.code)
                }
            } finally {
                discovery.close()
            }
        }

    @Test
    fun `resolver rejects incompatible protocol version from mDNS`() = runTest {
        val backend = FakeVeloCastNsdBackend()
        val discovery = VeloCastMdnsDiscovery(backend)
        try {
            discovery.startDiscovery()
            backend.emitResolved(
                DiscoveredHostServer(
                    serviceName = "VeloCast-dev-shizuku",
                    host = "192.168.1.77",
                    port = 27183,
                    record = VeloCastDiscoveryRecord(
                        deviceId = "dev-shizuku",
                        protocolVersion = 99
                    )
                )
            )
            val resolver = HostEndpointResolver(discovery, discoveryTimeoutMs = 500L)
            try {
                resolver.resolve("dev-shizuku", storedAddress = "192.168.1.12")
                fail("Expected VERSION_MISMATCH")
            } catch (e: SessionErrorException) {
                assertEquals(ErrorCode.VERSION_MISMATCH, e.error.code)
            }
        } finally {
            discovery.close()
        }
    }

    @Test
    fun `HostDirectServerLauncher builds PAIRING_SECRET endpoint from mDNS discovery`() = runTest {
        val backend = FakeVeloCastNsdBackend()
        val discovery = VeloCastMdnsDiscovery(backend)
        val store = InMemoryDeviceStore()
        val secret = SessionSecrets.generate()
        try {
            store.upsert(
                Device(
                    id = "dev-shizuku",
                    displayName = "Pixel Old",
                    lastAddress = "192.168.1.12",
                    method = LaunchMethod.SHIZUKU
                )
            )
            store.putDeviceSecret("dev-shizuku", secret)

            discovery.startDiscovery()
            backend.emitResolved(
                DiscoveredHostServer(
                    serviceName = "VeloCast-dev-shizuku",
                    host = "192.168.1.88",
                    port = 27222,
                    record = VeloCastDiscoveryRecord(
                        deviceId = "dev-shizuku",
                        protocolVersion = ProtocolV2.VERSION,
                        launchMethod = "shizuku"
                    )
                )
            )

            val resolver = HostEndpointResolver(discovery, discoveryTimeoutMs = 500L)
            val directLauncher = HostDirectServerLauncher(
                deviceId = "dev-shizuku",
                deviceStore = store,
                resolver = resolver
            )
            val phases = mutableListOf<LaunchPhase>()
            val endpoint = directLauncher.start { phases += it }
            assertEquals(listOf(LaunchPhase.DISCOVERING), phases)
            assertEquals("192.168.1.88", endpoint.host)
            assertEquals(27222, endpoint.port)
            assertEquals(DataChannelMode.DIRECT_TCP, endpoint.dataChannelMode)
            val auth = endpoint.authenticator as HkdfAuthenticator
            assertEquals(AuthMode.PAIRING_SECRET, auth.mode)
            assertTrue(endpoint.dataChannelReason?.contains("_velocast._tcp") == true)
            auth.close()
        } finally {
            secret.fill(0)
            discovery.close()
        }
    }

    private class FakeVeloCastNsdBackend : VeloCastNsdBackend {
        private var listener: VeloCastNsdDiscoveryListener? = null

        override fun startDiscovery(listener: VeloCastNsdDiscoveryListener): Closeable {
            this.listener = listener
            return Closeable { this.listener = null }
        }

        fun emitResolved(server: DiscoveredHostServer) {
            listener?.onServerResolved(server)
        }
    }
}
