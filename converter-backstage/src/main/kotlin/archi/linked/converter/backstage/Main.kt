package archi.linked.converter.backstage

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine.Command
import kotlin.system.exitProcess

@Command(
    name = "backstage2linkedarchi",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = ["Converts Backstage catalog YAML to Linked.Archi RDF (Backstage ontology)."],
    subcommands = [ConvertCommand::class, ValidateCommand::class]
)
class App

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(App(), args))
}
