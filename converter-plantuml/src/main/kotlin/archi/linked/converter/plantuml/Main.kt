package archi.linked.converter.plantuml

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine
import picocli.CommandLine.Command
import kotlin.system.exitProcess

@Command(
    name = "plantuml2linkedarchi",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = ["Convert PlantUML diagrams to Linked.Archi RDF (named-graph dataset, arch: aligned)."],
    subcommands = [ConvertCommand::class, ValidateCommand::class, RenderCommand::class]
)
class RootCommand : Runnable {
    override fun run() { CommandLine(this).usage(System.out) }
}

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(RootCommand(), args))
}
