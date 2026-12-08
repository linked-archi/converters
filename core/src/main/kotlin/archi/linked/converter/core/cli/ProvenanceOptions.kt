package archi.linked.converter.core.cli

import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.GitProvenance
import archi.linked.converter.core.ImageIdentity
import picocli.CommandLine.Option
import java.io.File
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * The options that decide what a run says about itself, shared by every `convert` command.
 *
 * A picocli `@Mixin` rather than a base class, because no converter command extends
 * [BaseConvertCommand] — they all implement `Runnable` directly, which is why options like
 * `--exclude-states` are declared five times over. A mixin shares these without asking five
 * commands to change their supertype.
 *
 * See [ADR 0008](../../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md).
 */
class ProvenanceOptions {

    /** Where the run's own start time comes from: picocli builds this as the command starts. */
    private val commandStarted: OffsetDateTime = OffsetDateTime.now()

    /** Whether to look for the commit the sources were read at. */
    enum class GitMode {
        /** Read GitLab and GitHub Actions metadata and the local checkout. */
        AUTO,

        /** Say nothing about git. */
        OFF,
    }

    /** Which clock the run's times come from. */
    enum class RunTimestamp {
        /**
         * The source commit's timestamp, which makes the *provenance graph* byte-stable for an
         * unchanged model at an unchanged commit — and with it the whole file, since no converter
         * writes a blank node ([archi.linked.converter.core.PartIri]). Falls back to [NOW] when no
         * commit could be found. See ADR 0008, decision 7.
         */
        COMMIT,

        /** The wall clock, which is what conversions have always recorded. */
        NOW,

        /** No run times at all, for output that must carry none. */
        NONE,
    }

    @Option(
        names = ["--git-provenance"],
        description = [
            "Record the commit the sources were read at: auto reads GitLab, GitHub Actions " +
                "and git metadata, off omits git provenance. Default: off."
        ],
    )
    var gitProvenanceValue: String = GitMode.OFF.name.lowercase()

    /**
     * [gitProvenanceValue] as a mode.
     *
     * Read case-insensitively, and named in the error when it is not a mode at all, because a
     * lifecycle state is read the same way — `--exclude-states Draft` works, so `--git-provenance
     * AUTO` has no business failing. See ADR 0004.
     */
    val gitProvenance: GitMode
        get() = parse(gitProvenanceValue, GitMode.entries, "--git-provenance")

    @Option(
        names = ["--image-ref"],
        description = [
            "The container image that is running, e.g. registry.example.org/converters@sha256:… " +
                "Overrides LA_IMAGE_REF and CI_JOB_IMAGE. Pin by digest for provenance that " +
                "identifies the build exactly; a moving tag cannot."
        ],
    )
    var imageRef: String? = null

    @Option(
        names = ["--run-timestamp"],
        description = [
            "Which clock the run's times come from: commit (byte-stable output for an unchanged " +
                "commit, with --git-provenance auto), now, or none. Default: now."
        ],
    )
    var runTimestampValue: String = RunTimestamp.NOW.name.lowercase()

    /** [runTimestampValue] as a source, read case-insensitively. See [gitProvenance]. */
    val runTimestamp: RunTimestamp
        get() = parse(runTimestampValue, RunTimestamp.entries, "--run-timestamp")

    /**
     * The run to describe, or null when this run should describe nothing.
     *
     * Call once per run, not once per file, so every model attributes itself to the same activity,
     * image and commit. Resolve it immediately before emitting: [RunTimestamp.NOW] reads the clock
     * here for the run's end time, having taken its start time when the command began.
     *
     * @param inputFile any source file of the run, used to locate the repository
     * @param entrypoint the converter that is running, e.g. `bpmn2linkedarchi`
     * @param indexFile the diagram index this run was given, or null when it was given none.
     *
     *   Located here rather than in an emitter because locating needs the run's commit, which is
     *   resolved on the line above. It is the input of the curated graph — the model resource, its
     *   folders and their ordering — so without it that graph is derived from nothing.
     */
    fun resolve(
        inputFile: File,
        entrypoint: String,
        env: Map<String, String> = System.getenv(),
        indexFile: File? = null,
    ): ConversionProvenance.Run {
        val commit = if (gitProvenance == GitMode.AUTO) {
            GitProvenance.detect(inputFile, env)
        } else {
            null
        }

        // `commit` without a commit would silently record the clock instead, so it falls back to
        // NOW rather than emitting nothing: the run did happen at a time, and the reason the commit
        // is missing is that git had nothing to say, which is not a reason to drop the time.
        val (startedAt, endedAt) = when (runTimestamp) {
            RunTimestamp.NONE -> null to null
            RunTimestamp.COMMIT -> commit?.committedAt?.let { it to it } ?: clockTimes()
            RunTimestamp.NOW -> clockTimes()
        }

        return ConversionProvenance.Run(
            image = ImageIdentity.resolve(entrypoint, imageRef, env),
            startedAt = startedAt,
            endedAt = endedAt,
            commit = commit,
            jobUrl = GitProvenance.jobUrl(env),
            // Only a file that is there. A path that names nothing would put a `prov:Entity` in the
            // graph for a file the run never read, which says less than saying nothing.
            index = indexFile?.takeIf { it.isFile }?.let { GitProvenance.locate(it, commit) },
        )
    }

    private fun clockTimes(): Pair<String, String> =
        iso(commandStarted) to iso(OffsetDateTime.now())

    private fun iso(at: OffsetDateTime): String = at.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private companion object {
        /**
         * [raw] as one of [accepted], ignoring case.
         *
         * Refused rather than defaulted when it matches nothing: silently reading an unrecognised
         * value as the default is how `status:` used to publish typos.
         */
        fun <E : Enum<E>> parse(raw: String, accepted: List<E>, option: String): E =
            accepted.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "Unknown value '$raw' for $option. Accepted: " +
                        accepted.joinToString(", ") { it.name.lowercase() } + "."
                )
    }
}
