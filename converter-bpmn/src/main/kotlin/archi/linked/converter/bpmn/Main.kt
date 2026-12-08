package archi.linked.converter.bpmn

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine
import picocli.CommandLine.Command
import kotlin.system.exitProcess

@Command(
    name = "bpmn2linkedarchi",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = ["Convert BPMN 2.0 XML to Linked.Archi RDF (named-graph dataset, CMOF-typed + arch: aligned)."],
    subcommands = [
        ConvertCommand::class,
        ValidateCommand::class,
        OntologyCommand::class,
        RenderCommand::class
    ]
)
class RootCommand : Runnable {
    override fun run() { CommandLine(this).usage(System.out) }
}

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(RootCommand(), args))
}
