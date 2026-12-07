import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.w3c.dom.Element

abstract class VerifyDependenciesAndLicensesTask : DefaultTask() {
    @get:InputFile
    abstract val versionCatalogFile: RegularFileProperty

    @get:InputFile
    abstract val dependenciesDocFile: RegularFileProperty

    @get:OutputFile
    abstract val markdownReportFile: RegularFileProperty

    @get:OutputFile
    abstract val jsonReportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val allowedLicenses = setOf(
            "Apache-2.0",
            "MIT",
            "Bouncy-Castle-MIT",
            "BSD-2-Clause",
            "BSD-3-Clause",
            "EPL-1.0",
            "EPL-2.0",
            "EDL-1.0",
            "ISC",
            "MPL-2.0",
            "Unlicense",
            "CC0-1.0",
            "Unicode-3.0",
            "ICU",
            "Zlib",
            "Public-Domain",
            "CDDL-1.0",
            "W3C"
        )
        val forbiddenFragments = listOf("GPL", "AGPL", "LGPL", "SSPL", "BUSL")

        val catalogMissing = checkVersionCatalogDocumented(
            versionCatalogFile.get().asFile,
            dependenciesDocFile.get().asFile
        )

        val components = linkedMapOf<String, ModuleComponentIdentifier>()
        val targetConfigNames = setOf(
            "compileClasspath",
            "runtimeClasspath",
            "testRuntimeClasspath",
            "debugCompileClasspath",
            "debugRuntimeClasspath",
            "releaseRuntimeClasspath",
            "debugUnitTestRuntimeClasspath",
            "debugAndroidTestRuntimeClasspath"
        )
        for (sub in project.subprojects) {
            for (cfg in sub.configurations) {
                if (cfg.isCanBeResolved && cfg.name in targetConfigNames) {
                    val result = cfg.incoming.resolutionResult
                    for (comp in result.allComponents) {
                        val id = comp.id
                        if (id is ModuleComponentIdentifier) {
                            val key = "${id.group}:${id.module}:${id.version}"
                            components.putIfAbsent(key, id)
                        }
                    }
                }
            }
        }

        val pomCache = mutableMapOf<String, File?>()
        prefetchPoms(components.values.toList(), pomCache)
        val verifiedNoPomLicenseOverrides = mapOf(
            // JitPack-generated POM for libsu 6.0.0 omits <licenses>; verified Apache-2.0 in docs/dependencies.md.
            "com.github.topjohnwu.libsu:core:6.0.0" to "Apache-2.0"
        )
        val entries = mutableListOf<Triple<String, List<String>, Boolean>>()
        val licenseViolations = mutableListOf<String>()

        for ((coord, id) in components.entries.sortedBy { it.key }) {
            val rawLicenses = resolvePomLicenses(id, pomCache, depth = 0)
            val normalized = rawLicenses.map { normalizeLicense(it) }.distinct().ifEmpty {
                listOfNotNull(verifiedNoPomLicenseOverrides[coord]).ifEmpty { listOf("UNKNOWN") }
            }
            val hasAllowed = normalized.any { it in allowedLicenses }
            val hasPureForbidden = !hasAllowed && normalized.any { lic ->
                forbiddenFragments.any { frag -> lic.uppercase().contains(frag) }
            }
            val ok = hasAllowed && !hasPureForbidden
            if (!ok) {
                licenseViolations += "$coord -> $normalized (raw: $rawLicenses)"
            }
            entries += Triple(coord, normalized, ok)
        }

        writeReports(entries, catalogMissing, licenseViolations)

        val errors = mutableListOf<String>()
        if (catalogMissing.isNotEmpty()) {
            errors += "Catalog libraries missing from docs/dependencies.md: $catalogMissing"
        }
        if (licenseViolations.isNotEmpty()) {
            errors += "Unapproved or unknown dependency licences:\n" +
                licenseViolations.joinToString("\n") { "  - $it" }
        }
        if (errors.isNotEmpty()) {
            throw GradleException(errors.joinToString("\n"))
        }
    }

    private fun checkVersionCatalogDocumented(catalog: File, doc: File): List<String> {
        val docText = doc.readText()
        val lines = catalog.readLines()
        var inLibraries = false
        val missing = mutableListOf<String>()
        val groupRegex = Regex("""group\s*=\s*"([^"]+)"""")
        val nameRegex = Regex("""name\s*=\s*"([^"]+)"""")

        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("[")) {
                inLibraries = line == "[libraries]"
            } else if (inLibraries && line.isNotEmpty() && !line.startsWith("#")) {
                val group = groupRegex.find(line)?.groupValues?.get(1)
                val name = nameRegex.find(line)?.groupValues?.get(1)
                if (group != null && name != null) {
                    val full = "$group:$name"
                    val documented = docText.contains(full) || docText.contains("`$name`") ||
                        docText.contains(", $name")
                    if (!documented) {
                        missing += full
                    }
                }
            }
        }
        return missing
    }

    private fun prefetchPoms(
        ids: List<ModuleComponentIdentifier>,
        pomCache: MutableMap<String, File?>
    ) {
        if (ids.isEmpty()) return
        val query = project.dependencies.createArtifactResolutionQuery()
            .forComponents(ids)
            .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
            .execute()
        for (comp in query.resolvedComponents) {
            val id = comp.id as? ModuleComponentIdentifier ?: continue
            val key = "${id.group}:${id.module}:${id.version}"
            val artifact = comp.getArtifacts(MavenPomArtifact::class.java).firstOrNull()
            pomCache[key] =
                (artifact as? org.gradle.api.artifacts.result.ResolvedArtifactResult)?.file
        }
    }

    private fun resolvePomLicenses(
        id: ModuleComponentIdentifier,
        pomCache: MutableMap<String, File?>,
        depth: Int
    ): List<String> {
        if (depth > 4) return emptyList()
        val key = "${id.group}:${id.module}:${id.version}"
        val pomFile = pomCache.getOrPut(key) {
            val query = project.dependencies.createArtifactResolutionQuery()
                .forComponents(id)
                .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
                .execute()
            val comp = query.resolvedComponents.firstOrNull()
            val artifact = comp?.getArtifacts(MavenPomArtifact::class.java)?.firstOrNull()
            (artifact as? org.gradle.api.artifacts.result.ResolvedArtifactResult)?.file
        }
        if (pomFile == null || !pomFile.isFile) return emptyList()

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pomFile)
        doc.documentElement.normalize()
        val root = doc.documentElement
        val directLicenses = extractDirectLicenses(root)
        if (directLicenses.isNotEmpty()) return directLicenses

        val parentEl = findDirectChild(root, "parent") ?: return emptyList()
        val pGroup = findDirectChildText(parentEl, "groupId") ?: return emptyList()
        val pArtifact = findDirectChildText(parentEl, "artifactId") ?: return emptyList()
        val pVersion = findDirectChildText(parentEl, "version") ?: return emptyList()
        val parentId = object : ModuleComponentIdentifier {
            override fun getGroup(): String = pGroup
            override fun getModule(): String = pArtifact
            override fun getVersion(): String = pVersion
            override fun getModuleIdentifier() =
                org.gradle.api.internal.artifacts.DefaultModuleIdentifier.newId(pGroup, pArtifact)
            override fun getDisplayName(): String = "$pGroup:$pArtifact:$pVersion"
        }
        return resolvePomLicenses(parentId, pomCache, depth + 1)
    }

    private fun extractDirectLicenses(root: Element): List<String> {
        val licensesEl = findDirectChild(root, "licenses") ?: return emptyList()
        val nodes = licensesEl.childNodes
        val result = mutableListOf<String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element && node.tagName == "license") {
                val name = findDirectChildText(node, "name").orEmpty().trim()
                val url = findDirectChildText(node, "url").orEmpty().trim()
                val label = listOf(name, url).filter { it.isNotEmpty() }.joinToString(" | ")
                if (label.isNotEmpty()) result += label
            }
        }
        return result
    }

    private fun findDirectChild(parent: Element, tagName: String): Element? {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element && node.tagName == tagName) return node
        }
        return null
    }

    private fun findDirectChildText(parent: Element, tagName: String): String? =
        findDirectChild(parent, tagName)?.textContent?.trim()

    private fun normalizeLicense(raw: String): String {
        val lower = raw.lowercase()
        return when {
            "apache" in lower -> "Apache-2.0"

            "bouncy castle" in lower -> "Bouncy-Castle-MIT"

            "mit" in lower || "opensource.org/licenses/mit" in lower -> "MIT"

            "eclipse public license 2.0" in lower || "epl-2.0" in lower || "epl 2.0" in lower ->
                "EPL-2.0"

            "eclipse public license" in lower || "epl-1.0" in lower || "epl 1.0" in lower ->
                "EPL-1.0"

            "eclipse distribution license" in lower || "edl-1.0" in lower -> "EDL-1.0"

            "bsd-2" in lower || "2-clause" in lower || "simplified bsd" in lower -> "BSD-2-Clause"

            "bsd" in lower -> "BSD-3-Clause"

            "mpl-2.0" in lower || "mozilla public license 2.0" in lower -> "MPL-2.0"

            "isc" in lower -> "ISC"

            "unlicense" in lower -> "Unlicense"

            "cc0" in lower -> "CC0-1.0"

            "unicode" in lower -> "Unicode-3.0"

            "icu" in lower -> "ICU"

            "zlib" in lower -> "Zlib"

            "cddl" in lower -> "CDDL-1.0"

            "w3c" in lower -> "W3C"

            "public domain" in lower -> "Public-Domain"

            else -> raw
        }
    }

    private fun writeReports(
        entries: List<Triple<String, List<String>, Boolean>>,
        catalogMissing: List<String>,
        violations: List<String>
    ) {
        val md = markdownReportFile.get().asFile
        md.parentFile.mkdirs()
        md.writeText(
            buildString {
                appendLine("# VeloCast Dependency & Licence Report")
                appendLine()
                appendLine("Total unique resolved artifacts: **${entries.size}**")
                appendLine("Catalog gaps: **${catalogMissing.size}**")
                appendLine("Licence violations: **${violations.size}**")
                appendLine()
                appendLine("| Coordinate | Licences | Status |")
                appendLine("| --- | --- | --- |")
                for ((coord, licenses, ok) in entries) {
                    appendLine(
                        "| `$coord` | ${licenses.joinToString(
                            ", "
                        )} | ${if (ok) "OK" else "FAIL"} |"
                    )
                }
            }
        )

        val json = jsonReportFile.get().asFile
        json.parentFile.mkdirs()
        json.writeText(
            buildString {
                appendLine("{")
                appendLine("  \"totalArtifacts\": ${entries.size},")
                appendLine(
                    "  \"catalogMissing\": [${catalogMissing.joinToString(", ") {
                        "\"$it\""
                    }}],"
                )
                appendLine("  \"violationsCount\": ${violations.size},")
                appendLine("  \"artifacts\": [")
                entries.forEachIndexed { idx, (coord, licenses, ok) ->
                    val comma = if (idx < entries.lastIndex) "," else ""
                    val lics = licenses.joinToString(", ") { "\"${it.replace("\"", "\\\"")}\"" }
                    appendLine(
                        "    {\"coordinate\": \"$coord\", \"licenses\": [$lics], \"ok\": $ok}$comma"
                    )
                }
                appendLine("  ]")
                appendLine("}")
            }
        )
    }
}

val verifyDependenciesAndLicenses = tasks.register<VerifyDependenciesAndLicensesTask>(
    "verifyDependenciesAndLicenses"
) {
    group = "verification"
    description =
        "Scans resolved external dependencies for approved licences and docs/dependencies.md parity."
    versionCatalogFile.set(rootProject.layout.projectDirectory.file("gradle/libs.versions.toml"))
    dependenciesDocFile.set(rootProject.layout.projectDirectory.file("docs/dependencies.md"))
    markdownReportFile.set(
        rootProject.layout.buildDirectory.file("reports/dependencies/dependency-license-report.md")
    )
    jsonReportFile.set(
        rootProject.layout.buildDirectory.file(
            "reports/dependencies/dependency-license-report.json"
        )
    )
    notCompatibleWithConfigurationCache("Resolves subproject dependency POMs for licence audit.")
}
