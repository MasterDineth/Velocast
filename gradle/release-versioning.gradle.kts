import java.io.File
import org.gradle.api.GradleException

data class VeloCastVersionInfo(val versionCode: Int, val versionName: String)

data class VeloCastSigningParams(
    val keystoreFile: File,
    val keystorePassword: String,
    val keyAlias: String,
    val keyPassword: String
)

fun parseVeloCastTag(rawTag: String): VeloCastVersionInfo? {
    val trimmed = rawTag.trim()
    val match = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-(.+))?$""").matchEntire(trimmed)
        ?: return null
    val major = match.groupValues[1].toIntOrNull() ?: return null
    val minor = match.groupValues[2].toIntOrNull() ?: return null
    val patch = match.groupValues[3].toIntOrNull() ?: return null
    val suffix = match.groupValues[4].takeIf { it.isNotBlank() }
    val suffixOffset = when {
        suffix == null -> 99

        else -> {
            val rcMatch = Regex("""^rc\.(\d+)$""", RegexOption.IGNORE_CASE).matchEntire(suffix)
            rcMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 98) ?: 0
        }
    }
    val code = major * 1_000_000 + minor * 10_000 + patch * 100 + suffixOffset
    val name = if (suffix != null) "$major.$minor.$patch-$suffix" else "$major.$minor.$patch"
    return VeloCastVersionInfo(versionCode = code, versionName = name)
}

fun resolveGitTagOrNull(): String? {
    val overrideProp = providers.gradleProperty("velocast.versionTag").orNull?.trim()
    if (!overrideProp.isNullOrEmpty()) return overrideProp
    val overrideEnv = providers.environmentVariable("VELOCAST_VERSION_TAG").orNull?.trim()
    if (!overrideEnv.isNullOrEmpty()) return overrideEnv

    fun runGit(vararg args: String): String? = try {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val out = process.inputStream.bufferedReader().readText().trim()
        if (process.waitFor() == 0 && out.isNotBlank()) out else null
    } catch (_: Exception) {
        null
    }

    return runGit("describe", "--tags", "--exact-match", "--match", "v[0-9]*")
        ?: runGit("describe", "--tags", "--match", "v[0-9]*", "--abbrev=7")
}

val resolvedVersion = resolveGitTagOrNull()?.let(::parseVeloCastTag)
    ?: VeloCastVersionInfo(versionCode = 2010000, versionName = "2.1.0-dev")

val keystorePath = providers.environmentVariable("VELOCAST_KEYSTORE_PATH").orNull
    ?: providers.gradleProperty("velocast.keystorePath").orNull
val keystorePassword = providers.environmentVariable("VELOCAST_KEYSTORE_PASSWORD").orNull
    ?: providers.gradleProperty("velocast.keystorePassword").orNull
val keyAlias = providers.environmentVariable("VELOCAST_KEY_ALIAS").orNull
    ?: providers.gradleProperty("velocast.keyAlias").orNull
val keyPassword = providers.environmentVariable("VELOCAST_KEY_PASSWORD").orNull
    ?: providers.gradleProperty("velocast.keyPassword").orNull
val requireSigning = providers.gradleProperty("velocast.requireReleaseSigning")
    .orNull
    ?.toBoolean() == true

val hasAllSigningInputs = !keystorePath.isNullOrBlank() &&
    !keystorePassword.isNullOrBlank() &&
    !keyAlias.isNullOrBlank() &&
    !keyPassword.isNullOrBlank()

val signingParams: VeloCastSigningParams? = if (hasAllSigningInputs) {
    val keystoreFile = File(requireNotNull(keystorePath))
    if (!keystoreFile.isFile) {
        throw GradleException(
            "VELOCAST_KEYSTORE_PATH does not exist: ${keystoreFile.absolutePath}"
        )
    }
    VeloCastSigningParams(
        keystoreFile = keystoreFile,
        keystorePassword = requireNotNull(keystorePassword),
        keyAlias = requireNotNull(keyAlias),
        keyPassword = requireNotNull(keyPassword)
    )
} else if (requireSigning) {
    throw GradleException(
        "Release signing requires VELOCAST_KEYSTORE_PATH, VELOCAST_KEYSTORE_PASSWORD, " +
            "VELOCAST_KEY_ALIAS, and VELOCAST_KEY_PASSWORD."
    )
} else {
    null
}

rootProject.extra["velocastVersionCode"] = resolvedVersion.versionCode
rootProject.extra["velocastVersionName"] = resolvedVersion.versionName
rootProject.extra["velocastSigningKeystoreFile"] = signingParams?.keystoreFile
rootProject.extra["velocastSigningKeystorePassword"] = signingParams?.keystorePassword
rootProject.extra["velocastSigningKeyAlias"] = signingParams?.keyAlias
rootProject.extra["velocastSigningKeyPassword"] = signingParams?.keyPassword
