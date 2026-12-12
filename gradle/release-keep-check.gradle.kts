import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class VerifyReleaseKeepRulesTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val serverDexJar: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val hostDexDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val viewerDexDir: DirectoryProperty

    @TaskAction
    fun verify() {
        val failures = mutableListOf<String>()

        val serverBytes = ZipFile(serverDexJar.get().asFile).use { zip ->
            val entry = zip.getEntry("classes.dex")
                ?: throw GradleException("Missing classes.dex in ${serverDexJar.get().asFile}")
            zip.getInputStream(entry).readBytes()
        }
        val serverIdx = parseDexFiles(listOf(serverBytes))
        assertSymbol(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/Main;",
            "main"
        )
        assertSymbol(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/CapabilityProbeMain;",
            "main"
        )
        assertSymbol(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/CleanUp;",
            "main"
        )
        assertSymbol(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/platform/FakeContext;",
            "getUserId"
        )
        assertType(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/platform/VirtualDisplayBridge;"
        )
        assertType(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/platform/BinderInjectorSink;"
        )
        assertType(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/platform/WifiLowLatencyShim;"
        )
        assertType(
            failures,
            ":server-core dex jar",
            serverIdx,
            "Lcom/mastersoft/velocast/server/platform/ShellAudioCaptureFactory;"
        )

        val hostDexBytes = collectDexBytes(hostDexDir.get().asFile)
        val hostIdx = parseDexFiles(hostDexBytes)
        assertSymbol(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lcom/mastersoft/velocast/launcher/shizuku/ServerUserService;",
            "<init>"
        )
        assertSymbol(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lcom/mastersoft/velocast/launcher/shizuku/IServerUserService\$Stub;",
            "asInterface"
        )
        assertType(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lrikka/shizuku/ShizukuProvider;"
        )
        assertType(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lrikka/shizuku/Shizuku;"
        )
        assertType(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lmoe/shizuku/api/BinderContainer;"
        )
        assertSymbol(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lcom/mastersoft/velocast/server/Main;",
            "main"
        )
        assertSymbol(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lcom/mastersoft/velocast/server/CleanUp;",
            "main"
        )
        assertSymbol(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lcom/mastersoft/velocast/server/platform/FakeContext;",
            "getUserId"
        )
        assertType(
            failures,
            ":app-host release dex",
            hostIdx,
            "Lcom/mastersoft/velocast/host/HostMainActivity;"
        )

        val viewerDexBytes = collectDexBytes(viewerDexDir.get().asFile)
        val viewerIdx = parseDexFiles(viewerDexBytes)
        assertType(
            failures,
            ":app-viewer release dex",
            viewerIdx,
            "Lcom/mastersoft/velocast/ConnectActivity;"
        )
        assertType(
            failures,
            ":app-viewer release dex",
            viewerIdx,
            "Lcom/mastersoft/velocast/VeloCastQuickSettingsTileService;"
        )
        assertType(
            failures,
            ":app-viewer release dex",
            viewerIdx,
            "Lorg/conscrypt/Conscrypt;"
        )

        if (failures.isNotEmpty()) {
            throw GradleException(
                "R8 keep-rule regression detected:\n" + failures.joinToString("\n") { " - $it" }
            )
        }
    }

    private fun collectDexBytes(dir: File): List<ByteArray> {
        val files = dir.walkTopDown()
            .filter { it.isFile && it.extension.equals("dex", ignoreCase = true) }
            .sortedBy { it.name }
            .toList()
        if (files.isEmpty()) {
            throw GradleException("No .dex files found in ${dir.absolutePath}")
        }
        return files.map { it.readBytes() }
    }

    private fun assertType(
        failures: MutableList<String>,
        target: String,
        index: Pair<Set<String>, Map<String, Set<String>>>,
        typeDescriptor: String
    ) {
        if (typeDescriptor !in index.first) {
            failures += "$target is missing kept type $typeDescriptor"
        }
    }

    private fun assertSymbol(
        failures: MutableList<String>,
        target: String,
        index: Pair<Set<String>, Map<String, Set<String>>>,
        typeDescriptor: String,
        methodName: String
    ) {
        if (index.second[typeDescriptor]?.contains(methodName) != true) {
            failures += "$target is missing kept method $typeDescriptor->$methodName"
        }
    }

    private fun parseDexFiles(
        dexFiles: List<ByteArray>
    ): Pair<Set<String>, Map<String, Set<String>>> {
        val types = HashSet<String>()
        val methods = HashMap<String, MutableSet<String>>()
        for (dex in dexFiles) {
            val buf = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
            val stringIdsSize = buf.getInt(0x38)
            val stringIdsOff = buf.getInt(0x3C)
            val strings = Array(stringIdsSize) { i ->
                readMutf8(dex, buf.getInt(stringIdsOff + i * 4))
            }
            val typeIdsSize = buf.getInt(0x40)
            val typeIdsOff = buf.getInt(0x44)
            val typeDescriptors = Array(typeIdsSize) { i ->
                strings[buf.getInt(typeIdsOff + i * 4)]
            }
            types.addAll(typeDescriptors)
            val methodIdsSize = buf.getInt(0x58)
            val methodIdsOff = buf.getInt(0x5C)
            for (i in 0 until methodIdsSize) {
                val base = methodIdsOff + i * 8
                val classIdx = buf.getShort(base).toInt() and 0xFFFF
                val nameIdx = buf.getInt(base + 4)
                methods.getOrPut(typeDescriptors[classIdx]) { HashSet() }.add(strings[nameIdx])
            }
        }
        return types to methods
    }

    private fun readMutf8(dex: ByteArray, startOffset: Int): String {
        var pos = startOffset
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

tasks.register<VerifyReleaseKeepRulesTask>("verifyReleaseKeepRules") {
    group = "verification"
    description =
        "Verifies R8-minified server dex jar and release APKs retain all reflection and Shizuku keep targets."
    dependsOn(
        ":server-core:assembleDexJar",
        ":app-host:minifyReleaseWithR8",
        ":app-viewer:minifyReleaseWithR8"
    )
    serverDexJar.set(
        project(":server-core").layout.buildDirectory.file("outputs/dex/velocast-server.jar")
    )
    hostDexDir.set(
        project(
            ":app-host"
        ).layout.buildDirectory.dir("intermediates/dex/release/minifyReleaseWithR8")
    )
    viewerDexDir.set(
        project(":app-viewer").layout.buildDirectory.dir(
            "intermediates/dex/release/minifyReleaseWithR8"
        )
    )
}
