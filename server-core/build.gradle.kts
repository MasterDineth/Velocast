import java.io.File
import java.time.LocalDateTime
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.detekt)
    jacoco
}

jacoco {
    toolVersion = libs.versions.jacoco.get()
}

android {
    namespace = "com.mastersoft.velocast.servercore"
    compileSdk = 36

    defaultConfig {
        minSdk = 30
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        debug {
            enableUnitTestCoverage = true
        }
    }

    testOptions {
        unitTests.all {
            it.extensions.configure(JacocoTaskExtension::class.java) {
                isIncludeNoLocationClasses = true
                excludes = listOf("jdk.internal.*")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":protocol"))
    implementation(libs.hiddenapibypass)
    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

val dexOutputJar = layout.buildDirectory.file("outputs/dex/velocast-server.jar")
val dexMappingFile = layout.buildDirectory.file("outputs/dex/velocast-server-mapping.txt")
val dexExtractDir = layout.buildDirectory.dir("tmp/assembleDexJar/extracted")
val consumerRulesFile = layout.projectDirectory.file("consumer-rules.pro")

tasks.withType<Test>().configureEach {
    dependsOn("assembleDexJar")
    systemProperty("velocast.serverDexJar", dexOutputJar.get().asFile.absolutePath)
}

tasks.register("assembleDexJar") {
    group = "build"
    description =
        "Shrinks, optimizes, and packages :server-core and its runtime classpath via R8 into a deterministic dex jar."
    dependsOn("syncReleaseLibJars")

    val mainClassesJar = layout.buildDirectory.file(
        "intermediates/aar_main_jar/release/syncReleaseLibJars/classes.jar"
    )
    val runtimeArtifacts = configurations.named("releaseRuntimeClasspath")
    val sdkDirectory = androidComponents.sdkComponents.sdkDirectory

    inputs.file(mainClassesJar)
    inputs.file(consumerRulesFile)
    inputs.files(runtimeArtifacts)
    outputs.file(dexOutputJar)
    outputs.file(dexMappingFile)

    doLast {
        val sdkRoot = sdkDirectory.get().asFile
        val isWindows = System.getProperty("os.name").orEmpty()
            .lowercase(Locale.ROOT)
            .contains("win")
        val javaName = if (isWindows) "bin/java.exe" else "bin/java"
        val javaExe = File(System.getProperty("java.home"), javaName)
        if (!javaExe.isFile) {
            throw GradleException("Could not find java executable at ${javaExe.absolutePath}")
        }
        val buildToolsDir = File(sdkRoot, "build-tools")
        val r8Jar = buildToolsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "lib/d8.jar").isFile }
            ?.maxByOrNull { it.name }
            ?.let { File(it, "lib/d8.jar") }
            ?: throw GradleException(
                "Could not find lib/d8.jar (containing R8) under ${buildToolsDir.absolutePath}"
            )
        val androidJar = File(sdkRoot, "platforms/android-36/android.jar")
        if (!androidJar.isFile) {
            throw GradleException("Could not find ${androidJar.absolutePath}")
        }

        val extractRoot = dexExtractDir.get().asFile
        extractRoot.deleteRecursively()
        extractRoot.mkdirs()

        val inputJars = mutableListOf<File>()
        val pgConfigs = mutableListOf<File>()
        inputJars += mainClassesJar.get().asFile
        pgConfigs += consumerRulesFile.asFile

        var aarIndex = 0
        for (artifact in runtimeArtifacts.get().files.sortedBy { it.name }) {
            if (artifact.extension.equals("jar", ignoreCase = true)) {
                inputJars += artifact
            } else if (artifact.extension.equals("aar", ignoreCase = true)) {
                val targetDir = File(extractRoot, "aar-${aarIndex++}")
                targetDir.mkdirs()
                ZipFile(artifact).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory) {
                            when {
                                entry.name == "classes.jar" ||
                                    (
                                        entry.name.startsWith(
                                            "libs/"
                                        ) && entry.name.endsWith(".jar")
                                        ) -> {
                                    val outFile = File(targetDir, File(entry.name).name)
                                    zip.getInputStream(entry).use { input ->
                                        outFile.outputStream().use { output ->
                                            input.copyTo(output)
                                        }
                                    }
                                    inputJars += outFile
                                }

                                entry.name == "proguard.txt" -> {
                                    val pgFile = File(targetDir, "proguard.txt")
                                    zip.getInputStream(entry).use { input ->
                                        pgFile.outputStream().use { output -> input.copyTo(output) }
                                    }
                                    pgConfigs += pgFile
                                }
                            }
                        }
                    }
                }
            }
        }

        val rawOutJar = File(extractRoot, "velocast-server-raw.jar")
        val outJar = dexOutputJar.get().asFile
        val mappingOut = dexMappingFile.get().asFile
        outJar.parentFile.mkdirs()
        if (rawOutJar.exists()) rawOutJar.delete()
        if (outJar.exists()) outJar.delete()
        if (mappingOut.exists()) mappingOut.delete()

        val cmd = mutableListOf(
            javaExe.absolutePath,
            "-cp",
            r8Jar.absolutePath,
            "com.android.tools.r8.R8",
            "--release",
            "--dex",
            "--min-api",
            "30",
            "--lib",
            androidJar.absolutePath,
            "--output",
            rawOutJar.absolutePath,
            "--pg-map-output",
            mappingOut.absolutePath
        )
        for (pg in pgConfigs) {
            cmd += "--pg-conf"
            cmd += pg.absolutePath
        }
        cmd.addAll(inputJars.map { it.absolutePath })

        val process = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw GradleException("R8 failed with exit code $exitCode:\n$output")
        }

        // Normalize ZIP timestamps and entry order for bit-for-bit reproducible dex jars.
        val fixedLocalTime = LocalDateTime.of(1980, 1, 1, 0, 0, 0)
        ZipFile(rawOutJar).use { sourceZip ->
            ZipOutputStream(outJar.outputStream().buffered()).use { destZip ->
                val sortedEntries = sourceZip.entries().toList().sortedBy { it.name }
                for (entry in sortedEntries) {
                    if (!entry.isDirectory) {
                        val normalized = ZipEntry(entry.name).apply {
                            timeLocal = fixedLocalTime
                        }
                        destZip.putNextEntry(normalized)
                        sourceZip.getInputStream(entry).use { input -> input.copyTo(destZip) }
                        destZip.closeEntry()
                    }
                }
            }
        }
    }
}

val jacocoExcludes = listOf("**/R.class", "**/R$*.class", "**/BuildConfig.*", "**/Manifest*.*")
val jacocoClassDirs = fileTree(
    layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")
) {
    exclude(jacocoExcludes)
}
val jacocoExecData = fileTree(layout.buildDirectory) {
    include(
        "jacoco/testDebugUnitTest.exec",
        "outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"
    )
}

val jacocoTestReport = tasks.register<JacocoReport>("jacocoTestReport") {
    dependsOn("testDebugUnitTest")
    group = "verification"
    description = "Generates JaCoCo coverage reports for :server-core."
    classDirectories.setFrom(jacocoClassDirs)
    sourceDirectories.setFrom(files("src/main/kotlin"))
    executionData.setFrom(jacocoExecData)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.register<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    dependsOn(jacocoTestReport)
    group = "verification"
    description = "Verifies minimum line coverage threshold for :server-core."
    classDirectories.setFrom(jacocoClassDirs)
    sourceDirectories.setFrom(files("src/main/kotlin"))
    executionData.setFrom(jacocoExecData)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.40".toBigDecimal()
            }
        }
    }
}
