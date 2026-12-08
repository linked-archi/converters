package archi.linked.converter.core

import java.io.File

/**
 * One artifact to write: a path, a serialization, and how much of the diagrams it carries.
 *
 * Spelled `path[:FORMAT[:PROFILE]]` on the command line, and `--output` is repeatable, so one
 * conversion writes every artifact a repository publishes:
 *
 * ```
 * --output out/model.trig \
 * --output out/model.ttl \
 * --output out/model-only.ttl:TURTLE:no-diagrams
 * ```
 *
 * The point of writing them together rather than running the converter once per file is not only the
 * saved work — although the parse and type mapping are repeated in full each time, which on a large
 * model is seconds. It is that separate runs disagree about themselves: each stamps its own
 * `prov:generatedAtTime`, so three files from one publish claim three different generation times, and
 * an aggregation store that loads them sees three activities where there was one.
 * [ConversionProvenance.Run] is resolved once per run precisely so every model agrees; invoking the
 * binary three times defeats it.
 */
data class OutputSpec(
    val file: File,
    val format: OutputFormat,
    val profile: ViewProfile,
) {
    /** How this artifact reads in a log line. */
    override fun toString(): String =
        "${file.path} (${format.name}${if (profile.isFiltering) ", ${profile.id}" else ""})"

    companion object {

        /**
         * `--output` help, shared so all six converters document the syntax in the same words.
         *
         * `const` because picocli's `description` is an annotation argument and so must be a
         * compile-time constant; a plain `val` array cannot be used there.
         */
        const val OUTPUT_HELP: String =
            "Output artifact, as path[:FORMAT[:PROFILE]]. Repeatable: give it several times to " +
                "write several artifacts from one conversion. " +
                "FORMAT is TRIG, TURTLE, JSONLD, RDFXML, NTRIPLES or NQUADS, defaulting to the file " +
                "extension or --format. " +
                "PROFILE is full, no-geometry, no-views or no-diagrams (default: full): full is " +
                "everything; no-geometry keeps the diagrams and what is on them but drops " +
                "coordinates and styling; no-views says which diagrams exist without their " +
                "contents; no-diagrams is the architecture alone. " +
                "Example: -o out/m.trig -o out/m.ttl -o out/m-model.ttl:TURTLE:no-diagrams"

        /** `--format` help, now a default for outputs that name none rather than a required option. */
        const val FORMAT_HELP: String =
            "Default output format for any --output that does not name one: " +
                "TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES | NQUADS. Optional — the file extension is " +
            "used " +
                "when neither is given."

        /**
         * Parses one `--output` value.
         *
         * The format and profile suffixes are both optional, and resolution runs
         * **inline token → `--format` → file extension**. That order is what keeps every existing
         * invocation working: `--output x.ttl --format TURTLE` has no inline token, so `--format`
         * still decides, and `--output x.trig` alone still infers from the extension as three of the
         * converters already did.
         *
         * ### Why the tail is validated rather than just split
         *
         * A path may legitimately contain a colon — a Windows drive letter, or any directory someone
         * named with one — so splitting on `:` unconditionally would corrupt those paths. Instead the
         * trailing segments are only taken as tokens when they actually name a format or a profile;
         * anything else is left as part of the path. `C:\out\model.ttl` therefore parses as a path,
         * because `\out\model.ttl` is not a format.
         *
         * @param raw the option value as typed
         * @param fallbackFormat the `--format` value, used when no inline token is given
         * @param warn called for a format that contradicts the file extension, which is legal but
         *   usually a mistake
         */
        fun parse(
            raw: String,
            fallbackFormat: OutputFormat? = null,
            /**
             * Format of last resort, after the extension has also failed to say.
             *
             * BPMN and PlantUML have always had one — TriG and Turtle respectively — so an output
             * with an unfamiliar extension and no `--format` wrote something rather than failing.
             * Kept so those two commands behave exactly as before; the converters that had no such
             * default still refuse.
             */
            lastResort: OutputFormat? = null,
            warn: (String) -> Unit = {},
        ): OutputSpec {
            val value = raw.trim()
            require(value.isNotEmpty()) { "An --output value cannot be empty." }

            var path = value
            var format: OutputFormat? = null
            var profile: ViewProfile? = null

            // Peel at most two recognised tokens off the end, right to left, so `path:FORMAT:PROFILE`
            // and `path:FORMAT` both work and an unrecognised tail stays in the path.
            repeat(2) {
                val cut = path.lastIndexOf(':')
                // `cut == 0` is allowed through so a value that is nothing but tokens — ':TURTLE' —
                // reduces to an empty path and gets the "no file path" message below, rather than
                // surviving as a path named ':TURTLE' and failing later with a confusing complaint
                // about an unrecognisable extension.
                if (cut < 0) return@repeat
                val tail = path.substring(cut + 1)
                val head = path.substring(0, cut)
                when {
                    profile == null && ViewProfile.fromString(tail) != null -> {
                        profile = ViewProfile.fromString(tail); path = head
                    }
                    format == null && OutputFormat.fromToken(tail) != null -> {
                        format = OutputFormat.fromToken(tail); path = head
                    }
                    else -> return@repeat
                }
            }

            require(path.isNotEmpty()) {
                "No file path in --output '$raw': it is all format and profile tokens. " +
                    "The shape is path[:FORMAT[:PROFILE]], for example 'out/model.ttl:TURTLE:no-diagrams'."
            }

            val byExtension = OutputFormat.fromFileName(path)
            val resolved = format ?: fallbackFormat ?: byExtension ?: lastResort ?: throw IllegalArgumentException(
                "Cannot tell what format to write '$path' in. Its extension names none of " +
                    "${OutputFormat.entries.joinToString(", ") { it.name }}, and neither the --output " +
                    "value nor --format says. Add one, e.g. '$path:TURTLE'."
            )

            // A stated format that contradicts the extension is allowed — someone may want Turtle in
            // a .txt — but it is far more often a typo, and a silently mislabelled artifact is the
            // kind of thing that is only noticed by whoever tries to load it.
            if (byExtension != null && byExtension != resolved) {
                warn(
                    "Output '$path' is being written as $resolved though its extension suggests " +
                        "$byExtension. Writing it anyway; rename the file or change the format if " +
                        "that was not deliberate."
                )
            }

            return OutputSpec(File(path), resolved, profile ?: ViewProfile.FULL)
        }

        /**
         * Parses every `--output` value, refusing a run that would write one path twice.
         *
         * Two specs for one file mean the second silently wins, so a repository would publish an
         * artifact whose contents depend on argument order. Since the whole point here is emitting
         * several *different* artifacts, a repeated path is a mistake worth stopping for.
         */
        /**
         * Resolves the `--output` and `--format` options of a `convert` command.
         *
         * The one place the two options meet, so every converter reads them the same way. `--format`
         * is optional here even for the three commands that used to require it: the extension already
         * answers the question in almost every invocation, and `OutputFormat.fromFileName` had been
         * doing exactly that for the other three all along.
         *
         * @throws IllegalArgumentException if [formatName] is given but names no known format —
         *   refused rather than ignored, since falling back to an extension would write a different
         *   serialization than the one asked for
         */
        fun fromOptions(
            raws: List<String>,
            formatName: String?,
            lastResort: OutputFormat? = null,
            warn: (String) -> Unit = {},
        ): List<OutputSpec> {
            require(raws.isNotEmpty()) { "At least one --output is required." }
            val fallback = formatName?.let {
                // `fromToken`, so `--format ttl` is read as Turtle. It used to be accepted only by
                // accident — unrecognised, then silently replaced by whatever the filename suggested.
                OutputFormat.fromToken(it) ?: throw IllegalArgumentException(
                    "Unknown --format '$it'. Accepted: " +
                        OutputFormat.entries.joinToString(", ") { f -> f.name } +
                        " (a file extension such as 'ttl' or 'trig' is also understood)."
                )
            }
            return parseAll(raws, fallback, lastResort, warn)
        }

        fun parseAll(
            raws: List<String>,
            fallbackFormat: OutputFormat? = null,
            lastResort: OutputFormat? = null,
            warn: (String) -> Unit = {},
        ): List<OutputSpec> {
            val specs = raws.map { parse(it, fallbackFormat, lastResort, warn) }
            val duplicates = specs.groupBy { it.file.path }.filterValues { it.size > 1 }
            require(duplicates.isEmpty()) {
                "The same output path was given more than once: " +
                    duplicates.keys.joinToString(", ") +
                    ". Each --output must name a different file, or one would overwrite another."
            }
            return specs
        }
    }
}
