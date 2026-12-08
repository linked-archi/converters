plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(25)
}

// ── Executable specifications ────────────────────────────────────────────────
//
// The Gherkin features in src/test/resources/features describe the CLI contract:
// what an index means, which IRIs a run mints, and how a bad index fails. They are
// the executable half of docs/architecture/diagram-index.md.
//
// Scenarios drive the **built fat JARs as subprocesses** rather than calling the
// commands in-process, for two reasons:
//   1. The commands end in exitProcess(), which would take the test JVM with them.
//   2. Exit codes and the [ERROR] / [WARN] lines are part of the contract, and a
//      subprocess is the only place they exist.
//
// Run with:  ./gradlew :spec:test
//            ./gradlew :spec:test --tests '*' -Dcucumber.filter.tags='@grouping'

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:${property("junitVersion")}")
    testImplementation(platform("io.cucumber:cucumber-bom:${property("cucumberVersion")}"))
    testImplementation("io.cucumber:cucumber-java")
    testImplementation("io.cucumber:cucumber-junit-platform-engine")
    // Gives Cucumber a way to construct the step class with its ConverterWorld, and a fresh
    // world per scenario — which is what keeps scenarios independent.
    testImplementation("io.cucumber:cucumber-picocontainer")
    testImplementation("org.junit.platform:junit-platform-suite")
    // Assertions read the emitted RDF rather than grepping text, so a scenario says
    // "one element" and means one subject in the graph.
    testImplementation(platform("org.eclipse.rdf4j:rdf4j-bom:${property("rdf4jVersion")}"))
    testImplementation("org.eclipse.rdf4j:rdf4j-model")
    testImplementation("org.eclipse.rdf4j:rdf4j-rio-trig")
    testImplementation("org.eclipse.rdf4j:rdf4j-rio-turtle")
}

val converterJars = listOf(
    ":converter-bpmn" to "bpmn2linkedarchi.jar",
    ":converter-plantuml" to "plantuml2linkedarchi.jar",
    ":converter-backstage" to "backstage2linkedarchi.jar",
    ":converter-leanix" to "leanix2linkedarchi.jar",
)

tasks.test {
    useJUnitPlatform()
    // The specs exercise the published artifact, so it has to exist first.
    converterJars.forEach { (module, _) -> dependsOn("$module:shadowJar") }
    // The JARs run as subprocesses, outside the test classpath. Track their contents so a
    // converter change invalidates cached spec results as well as rebuilding the artifact.
    inputs.files(converterJars.map { (module, jar) ->
        project(module).layout.buildDirectory.file("libs/$jar")
    }).withPropertyName("converterJars").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("spec.jarDir", layout.projectDirectory.dir("..").asFile.absolutePath)
    systemProperty("cucumber.junit-platform.naming-strategy", "long")
    // Gradle keeps -D for its own JVM, so a tag filter has to be forwarded explicitly for
    // `./gradlew :spec:test -Dcucumber.filter.tags='@grouping'` to mean anything.
    System.getProperty("cucumber.filter.tags")?.let { systemProperty("cucumber.filter.tags", it) }
    // Cucumber writes a readable summary; without this the report is one opaque line.
    systemProperty("cucumber.plugin", "pretty, summary")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
    }
}
