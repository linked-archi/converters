package archi.linked.converter.archimate

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine.Command
import kotlin.system.exitProcess

@Command(
    name = "archimate2linkedarchi",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = ["Converts ArchiMate Exchange XML to Linked.Archi RDF."],
    subcommands = [
        ConvertCommand::class,
        ValidateCommand::class
    ]
)
class App

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(App(), args))
}
