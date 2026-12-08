plugins {
    kotlin("jvm")
    application
    id("com.gradleup.shadow")
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass.set("archi.linked.backstage.pull.MainKt")
}

dependencies {
    // For the shared CLI conventions — CliRunner's exit codes and ManifestVersionProvider — and for
    // two formats core owns: SourceMap, which this tool writes and backstage2linkedarchi reads, and
    // DiagramsIndex.ID_PATTERN, which generated ids are validated against so a generated index cannot
    // fail the converter that reads it. No RDF is produced here.
    implementation(project(":core"))

    // CLI
    implementation("info.picocli:picocli:${property("picocliVersion")}")

    // JSON: the GitLab repository files API response.
    implementation("com.google.code.gson:gson:${property("gsonVersion")}")

    // YAML: the sources manifest, the source map, and the generated catalog index.
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")

    runtimeOnly("ch.qos.logback:logback-classic:${property("logbackVersion")}")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:${property("junitVersion")}")
}

tasks.test { useJUnitPlatform() }

tasks.withType<Jar>().configureEach {
    manifest {
        attributes(
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version
        )
    }
}

tasks.shadowJar {
    archiveBaseName.set("backstage-pull")
    archiveClassifier.set("")
    archiveVersion.set("")
    mergeServiceFiles()
    // Matches leanix-pull. This module pulls in core, which brings RDF4J, and rdf4j-shacl and
    // rdf4j-queryalgebra-evaluation both ship
    // META-INF/services/org.eclipse.rdf4j.query.algebra.evaluation.function.Function — one file
    // replaces the other without this, which is only reachable through the fat JAR.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
}

tasks.build { dependsOn(tasks.shadowJar) }
