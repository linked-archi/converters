package archi.linked.converter.core.cli

import picocli.CommandLine.IVersionProvider

/**
 * Reports the version recorded in the running JAR's manifest
 * (`Implementation-Version`, set from the Gradle project version).
 *
 * Every converter uses this instead of a hardcoded `@Command(version = [...])`
 * string, so `--version` can never drift away from the artifact it came from.
 * When running from a plain class directory (an IDE run, or `gradle run`) there
 * is no manifest, and the version reads `dev`.
 */
class ManifestVersionProvider : IVersionProvider {

    override fun getVersion(): Array<String> {
        val pkg = ManifestVersionProvider::class.java.`package`
        val version = pkg?.implementationVersion ?: "dev"
        return arrayOf("\${COMMAND-FULL-NAME} $version")
    }
}
