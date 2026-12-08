package archi.linked.converter.leanix

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine.Command
import kotlin.system.exitProcess

@Command(
    name = "leanix2linkedarchi",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = [
        "Converts a LeanIX fact sheet export to Linked.Archi RDF. Fetch the export with 'leanix-pull'.",
    ],
    subcommands = [ConvertCommand::class, MappingReportCommand::class, ValidateCommand::class],
)
class App

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(App(), args))
}
