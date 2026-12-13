@file:Suppress("MagicNumber")

package com.mastersoft.velocast.server

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that R8 minification of `:server-core` (`assembleDexJar`) preserves every
 * `app_process` entry point and reflection-invoked hidden-API shim member (`BLD-03`).
 */
class KeepRulesRegressionTest {

    @Test
    fun `minified server dex jar retains all entry points and reflection shims`() {
        val jarPath = System.getProperty(DEX_JAR_PATH_PROP)
            ?.takeIf { it.isNotBlank() }
            ?: "build/outputs/dex/velocast-server.jar"
        val jarFile = File(jarPath)
        assertTrue(
            "Expected R8-minified dex jar at ${jarFile.absolutePath}. Run :server-core:assembleDexJar.",
            jarFile.isFile
        )

        val dexBytes = ZipFile(jarFile).use { zip ->
            val entry = zip.getEntry("classes.dex")
                ?: error("Missing classes.dex inside ${jarFile.absolutePath}")
            zip.getInputStream(entry).readBytes()
        }

        val index = DexSymbolIndex.parse(dexBytes)

        assertTrue(
            "Main.main([Ljava/lang/String;)V stripped or renamed by R8",
            index.hasMethod("Lcom/mastersoft/velocast/server/Main;", "main")
        )
        assertTrue(
            "CapabilityProbeMain.main stripped or renamed by R8",
            index.hasMethod("Lcom/mastersoft/velocast/server/CapabilityProbeMain;", "main")
        )
        assertTrue(
            "CleanUp.main stripped or renamed by R8",
            index.hasMethod("Lcom/mastersoft/velocast/server/CleanUp;", "main")
        )
        assertFakeContextSymbols(index)
        assertPlatformShimSymbols(index)
    }

    private fun assertFakeContextSymbols(index: DexSymbolIndex) {
        val fakeContext = "Lcom/mastersoft/velocast/server/platform/FakeContext;"
        assertTrue("FakeContext class stripped or renamed by R8", index.hasType(fakeContext))
        assertTrue(
            "FakeContext.getUserId() stripped or renamed by R8",
            index.hasMethod(fakeContext, "getUserId")
        )
        assertTrue(
            "FakeContext.getBasePackageName() stripped or renamed by R8",
            index.hasMethod(fakeContext, "getBasePackageName")
        )
        assertTrue(
            "FakeContext.getDeviceId() stripped or renamed by R8",
            index.hasMethod(fakeContext, "getDeviceId")
        )
    }

    private fun assertPlatformShimSymbols(index: DexSymbolIndex) {
        assertTrue(
            "PlatformContext interface stripped or renamed by R8",
            index.hasType("Lcom/mastersoft/velocast/server/platform/PlatformContext;")
        )
        assertTrue(
            "VirtualDisplayBridge class stripped or renamed by R8",
            index.hasType("Lcom/mastersoft/velocast/server/platform/VirtualDisplayBridge;")
        )
        assertTrue(
            "BinderInjectorSink class stripped or renamed by R8",
            index.hasType("Lcom/mastersoft/velocast/server/platform/BinderInjectorSink;")
        )
        assertTrue(
            "WifiLowLatencyShim class stripped or renamed by R8",
            index.hasType("Lcom/mastersoft/velocast/server/platform/WifiLowLatencyShim;")
        )
        assertTrue(
            "HiddenApiBypass Helper\$* member names stripped by R8",
            index.hasString("declaringClass") && index.hasString("cachedSpreadInvoker")
        )
    }

    private class DexSymbolIndex(
        private val strings: Set<String>,
        private val types: Set<String>,
        private val methodsByClass: Map<String, Set<String>>
    ) {
        fun hasString(value: String): Boolean = value in strings

        fun hasType(descriptor: String): Boolean = descriptor in types

        fun hasMethod(classDescriptor: String, methodName: String): Boolean =
            methodsByClass[classDescriptor]?.contains(methodName) == true

        companion object {
            private const val STRING_IDS_SIZE_OFF = 0x38
            private const val STRING_IDS_OFF_OFF = 0x3C
            private const val TYPE_IDS_SIZE_OFF = 0x40
            private const val TYPE_IDS_OFF_OFF = 0x44
            private const val METHOD_IDS_SIZE_OFF = 0x58
            private const val METHOD_IDS_OFF_OFF = 0x5C

            fun parse(dex: ByteArray): DexSymbolIndex {
                val buf = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
                val stringIdsSize = buf.getInt(STRING_IDS_SIZE_OFF)
                val stringIdsOff = buf.getInt(STRING_IDS_OFF_OFF)
                val strings = Array(stringIdsSize) { i ->
                    val dataOff = buf.getInt(stringIdsOff + i * 4)
                    readMutf8String(dex, dataOff)
                }

                val typeIdsSize = buf.getInt(TYPE_IDS_SIZE_OFF)
                val typeIdsOff = buf.getInt(TYPE_IDS_OFF_OFF)
                val typeDescriptors = Array(typeIdsSize) { i ->
                    val stringIdx = buf.getInt(typeIdsOff + i * 4)
                    strings[stringIdx]
                }

                val methodIdsSize = buf.getInt(METHOD_IDS_SIZE_OFF)
                val methodIdsOff = buf.getInt(METHOD_IDS_OFF_OFF)
                val methods = HashMap<String, MutableSet<String>>()
                for (i in 0 until methodIdsSize) {
                    val base = methodIdsOff + i * 8
                    val classIdx = buf.getShort(base).toInt() and 0xFFFF
                    val nameIdx = buf.getInt(base + 4)
                    val className = typeDescriptors[classIdx]
                    val methodName = strings[nameIdx]
                    methods.getOrPut(className) { HashSet() }.add(methodName)
                }
                return DexSymbolIndex(strings.toHashSet(), typeDescriptors.toHashSet(), methods)
            }

            private fun readMutf8String(dex: ByteArray, startOffset: Int): String {
                var pos = startOffset
                // Skip ULEB128 UTF-16 length prefix
                while ((dex[pos].toInt() and 0x80) != 0) {
                    pos++
                }
                pos++
                var end = pos
                while (end < dex.size && dex[end] != 0.toByte()) {
                    end++
                }
                return String(dex, pos, end - pos, StandardCharsets.UTF_8)
            }
        }
    }

    private companion object {
        const val DEX_JAR_PATH_PROP = "velocast.serverDexJar"
    }
}
