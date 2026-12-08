package archi.linked.converter.core

/**
 * Works out which build of the converters is running.
 *
 * A container cannot discover its own tag or digest — there is no API inside it for that — so the
 * identity has to arrive from outside. The digest in particular *cannot* be baked in at image build
 * time, because it does not exist until after `docker push`. That is why what the caller says
 * outranks anything baked in: a pipeline that pins `image: …@sha256:…` knows the exact truth about
 * what ran, and GitLab hands it over in `CI_JOB_IMAGE`.
 *
 * When nothing says, no image claim is made. The version is still reported, so the code that
 * produced a graph is always identified, but a guessed reference would be worse than none.
 *
 * See [ADR 0008](../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md).
 */
object ImageIdentity {

    /** Set by a caller that knows which image it ran, and outranks [ENV_BAKED]. */
    const val ENV_OVERRIDE = "LA_IMAGE_REF"

    /** Baked into the image at build time. The tag and revision are knowable then; the digest is not. */
    const val ENV_BAKED = "LA_IMAGE_REF_BUILD"

    /** Baked in alongside [ENV_BAKED]: the converter commit this build came from, as a bare sha. */
    const val ENV_REVISION = "LA_SOURCE_REVISION"

    /** Baked in alongside [ENV_REVISION]: the converter project, for composing a commit URL. */
    const val ENV_SOURCE_URL = "LA_SOURCE_URL"

    /** A ready-made revision URL, for a caller that would rather supply one than have it composed. */
    const val ENV_REVISION_URL = "LA_SOURCE_REVISION_URL"

    /**
     * The agent description for this run.
     *
     * @param entrypoint which converter ran, e.g. `bpmn2linkedarchi`. One image holds all of them,
     *   so which one ran is part of the answer.
     * @param explicit the value of `--image-ref`, which outranks every environment source
     */
    fun resolve(
        entrypoint: String,
        explicit: String? = null,
        env: Map<String, String> = System.getenv(),
        version: String? = manifestVersion(),
    ): ConversionProvenance.ConverterImage = ConversionProvenance.ConverterImage(
        entrypoint = entrypoint,
        version = version,
        reference = explicit?.takeIf { it.isNotBlank() }
            ?: env[ENV_OVERRIDE]?.takeIf { it.isNotBlank() }
            ?: env["CI_JOB_IMAGE"]?.takeIf { it.isNotBlank() }
            ?: env[ENV_BAKED]?.takeIf { it.isNotBlank() },
        revisionUrl = revisionUrl(env),
    )

    /**
     * Where the converter revision can be read, or null when this build does not know its own.
     *
     * Composed from a sha and a project rather than baked as a URL, because an image built without
     * build args would otherwise carry `…/-/commit/` — a link to nothing, published as fact. Both
     * parts have to be present for a URL to be claimed.
     */
    private fun revisionUrl(env: Map<String, String>): String? {
        env[ENV_REVISION_URL]?.takeIf { it.isNotBlank() }?.let { return it }
        val revision = env[ENV_REVISION]?.takeIf { it.isNotBlank() } ?: return null
        val project = env[ENV_SOURCE_URL]?.takeIf { it.isNotBlank() }?.trimEnd('/') ?: return null
        return GitProvenance.commitUrl(project, revision)
    }

    /**
     * The version from the running JAR's manifest, or null outside a JAR.
     *
     * Same source as `--version`, so a graph cannot claim a version the CLI disagrees with.
     */
    fun manifestVersion(): String? =
        ImageIdentity::class.java.`package`?.implementationVersion
}
