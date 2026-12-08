package archi.linked.converter.structurizr

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine.Command
import kotlin.system.exitProcess

@Command(
    name = "structurizr2linkedarchi",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = ["Converts Structurizr workspace JSON to Linked.Archi RDF (C4 ontology)."],
    subcommands = [ConvertCommand::class, ValidateCommand::class]
)
class App

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(App(), args))
}
