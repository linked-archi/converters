package archi.linked.converter.core

import java.security.MessageDigest

/**
 * Bounds the length of a minted IRI path segment.
 *
 * ## Why an identifier needs a length limit at all
 *
 * An IRI has no length limit, but the things built from one do. A path segment becomes a **filename**
 * the moment anything materialises the graph as files — the `rdf2docs` generator writes one document
 * per resource — and every mainstream filesystem caps a single name at 255 bytes. Beyond that the
 * write fails, and because it fails at the last step it takes the whole publication with it.
 *
 * ## Why this got worse before it got better
 *
 * A converter with no identifiers of its own has to synthesise one. For a PlantUML relationship that
 * means composing the two endpoint ids and the label (ADR 0005), which is right for *identity* — a
 * call and its reply become two resources instead of colliding on one — but wrong for *length*,
 * because it concatenates three pieces of unbounded author-supplied text.
 *
 * It gets long in ordinary use rather than pathological use. A diagram that identifies a participant
 * by URL, which is what authors do when a participant is an API with a published contract, produces a
 * segment like:
 *
 * ```
 * https_git.example.org_group-one_spec-registry_alpha-api_-_blob_main_openapi.yaml_alpha-api__
 * https_git.example.org_group-two_platform_beta-proxy_-_blob_develop_beta-proxy-2.0.yml_beta__
 * wait_for_confirmation
 * ```
 *
 * On the corpus that prompted this, 116 segments exceeded 255 bytes and the longest reached 644.
 *
 * ## The rule
 *
 * ```
 * segment = readable.take(READABLE_BUDGET) + "__" + digest(readable)
 * ```
 *
 * The readable form is truncated for legibility and a [DIGEST_CHARS]-character digest of the **whole**
 * untruncated form is appended to carry the identity. So the segment stays greppable — an operator
 * reading a graph can still see which participants and which label it came from — while its length is
 * fixed no matter how long the inputs were.
 *
 * The untruncated readable form is not lost: converters publish it as `skos:notation`, which is what
 * that property is for, and it is the way back from a digest to the arrow that produced it.
 *
 * ## Why every segment is hashed, not only the long ones
 *
 * Leaving short ids alone is tempting: it would keep most IRIs exactly as they are today and change
 * only the ones that break. It was rejected because it makes the *scheme* depend on the length, and
 * that boundary is invisible. An author who lengthens a label from 178 to 182 characters, or renames a
 * participant, would silently move a published IRI from one scheme to the other — an identity change
 * with no visible cause, which is the hardest kind to diagnose.
 *
 * One unconditional rule costs a single, declared, one-time change of every relationship IRI, which
 * the identity lock is built to surface (`--allow-identity-change`). A conditional rule costs an
 * unbounded number of undeclared ones, arriving whenever an edit happens to cross the line.
 *
 * ## Why a digest and not a counter
 *
 * A counter would be shorter still, but it is assigned by order of appearance, so inserting an arrow
 * renumbers the ones after it and moves their IRIs. A digest is a function of content alone: the same
 * arrow drawn in two views digests the same, which is what makes the two views merge into one
 * resource, and an arrow added elsewhere changes nothing.
 */
object IriSegment {

    /** The filesystem limit a single path segment has to fit inside. */
    const val MAX_BYTES = 255

    /**
     * How much of the readable form is kept for legibility.
     *
     * Deliberately well short of [MAX_BYTES]. A consumer that writes one file per resource appends its
     * own extension, and it may prefix or suffix the name; leaving roughly 50 bytes of headroom means
     * the limit is not reached by something the converter cannot see.
     */
    const val READABLE_BUDGET = 180

    /**
     * Hex characters of digest kept, so 80 bits.
     *
     * The population at risk is one model's relationships — tens of thousands at the extreme — and at
     * 80 bits the chance of any two colliding stays below one in a trillion. Full SHA-256 would be 64
     * characters and buy nothing, since the budget above is what makes the segment fit.
     */
    const val DIGEST_CHARS = 20

    /**
     * The bounded, identity-carrying segment for [readable].
     *
     * Deterministic and content-addressed: equal [readable] in gives equal segment out, in any run, in
     * any order, in any process. That is what lets two views of one model mint the same IRI for the
     * same arrow and merge into one resource.
     */
    fun bounded(readable: String): String {
        val head = readable.take(READABLE_BUDGET).trimEnd('_')
        return "${head}__${digest(readable)}"
    }

    /**
     * The first [DIGEST_CHARS] hex characters of the SHA-256 of [readable].
     *
     * SHA-256 because it is available everywhere without a dependency and is stable across JVM
     * versions — an id scheme must not shift underneath a published graph. `hashCode()` would not do:
     * it is unspecified across implementations, and nothing guarantees it from one release to the next.
     */
    fun digest(readable: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(readable.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(DIGEST_CHARS)
    }

    /** Whether [segment] fits the filesystem limit, measured in bytes rather than characters. */
    fun fits(segment: String): Boolean = segment.toByteArray(Charsets.UTF_8).size <= MAX_BYTES

    /**
     * [id] as one IRI path segment: as it is when it is a plain one, percent-encoded otherwise (DD-41).
     *
     * Plain is what an IRI path segment may hold unencoded (RFC 3987 `isegment`): unreserved characters,
     * sub-delimiters, `:` and `@`, a `%` escape, and characters beyond ASCII. A source identifier is
     * almost always plain and keeps its IRI; one that is not, such as a Structurizr view key with a space,
     * would otherwise give no IRI at all. It is encoded as the ArchiMate converter encodes every id
     * (`URLEncoder`, with `%20` for a space), so the two agree where both encode.
     */
    fun pathSegment(id: String): String =
        if (PLAIN_SEGMENT.matches(id)) id
        else java.net.URLEncoder.encode(id, Charsets.UTF_8).replace("+", "%20")

    /** Each `/`-separated part of [id] as a [pathSegment], the `/` between them kept: a compound identity. */
    fun pathSegments(id: String): String = id.split('/').joinToString("/") { pathSegment(it) }

    private val PLAIN_SEGMENT = Regex("""(?:[A-Za-z0-9\-._~!$&'()*+,;=:@]|%[0-9A-Fa-f]{2}|[^\x00-\x7F])+""")
}
