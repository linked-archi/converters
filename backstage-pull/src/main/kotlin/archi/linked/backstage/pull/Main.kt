package archi.linked.backstage.pull

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine.Command
import kotlin.system.exitProcess

/**
 * Collects `catalog-info.yaml` from the repositories a manifest names. Converts nothing.
 *
 * A Backstage catalog is not one file in one place. It is one descriptor per service, each living in
 * the repository of the service it describes, and a graph of the whole estate is built by fetching all
 * of them. That makes this the only input in the project which is **pulled** rather than committed
 * beside the model, and it is why the tool exists.
 *
 * Fetching is separate from converting for the reasons `leanix-pull` gives — different failure modes,
 * different cadence, reproducibility, reviewability — plus one specific to this source:
 *
 *  - **Only the request knows the commit.** A fetch of `catalog-info.yaml` at a ref resolves to a
 *    commit, and that fact exists only at the moment of the request. Once the file is sitting in a
 *    working tree it is indistinguishable from any other file, and the repository doing the converting
 *    can say nothing about where it came from. So the puller records it, in a source map the converter
 *    reads with `--source-map`. Without that, `--git-provenance auto` attributes every pulled file to
 *    the pipeline's own repository and composes forge URLs for paths that repository has never held.
 *
 * Two artifacts come out of a pull, and they have opposite ownership on purpose:
 *
 *  - the **source map** is machine-owned and rewritten every pull, because a commit changes;
 *  - the **catalog index** is editorial — model id, lifecycle state, extension statements — so it is
 *    written once, on request, and never overwritten.
 */
@Command(
    name = "backstage-pull",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = [
        "Fetches Backstage catalog descriptors from the repositories a manifest names, and records " +
            "the repository, ref and commit each one came from so backstage2linkedarchi can say " +
            "where an entity is from. Produces no RDF.",
    ],
    subcommands = [
        PullCommand::class,
        WriteIndexCommand::class,
    ],
)
class App

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(App(), args))
}
