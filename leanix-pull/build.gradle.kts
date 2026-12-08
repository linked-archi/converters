plugins {
    kotlin("jvm")
    application
    id("com.gradleup.shadow")
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass.set("archi.linked.leanix.pull.MainKt")
}

dependencies {
    // Only for the shared CLI conventions — CliRunner's exit codes, ManifestVersionProvider,
    // and DiagramsIndex.ID_PATTERN, which this tool validates generated model ids against so a
    // generated index cannot fail the converter that reads it. No RDF is produced here.
    implementation(project(":core"))

    // CLI
    implementation("info.picocli:picocli:${property("picocliVersion")}")

    // JSON: the GraphQL wire format and the canonical export. Same library the Structurizr
    // converter already reads workspace JSON with.
    implementation("com.google.code.gson:gson:${property("gsonVersion")}")

    // YAML: the pull configuration, and the generated fact sheet index.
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
    archiveBaseName.set("leanix-pull")
    archiveClassifier.set("")
    archiveVersion.set("")
    mergeServiceFiles()
    // RDF4J discovers SPARQL functions through the ServiceLoader, and rdf4j-shacl and
    // rdf4j-queryalgebra-evaluation both ship
    // META-INF/services/org.eclipse.rdf4j.query.algebra.evaluation.function.Function. Without the
    // duplicate strategy set here, one file replaced the other and the 61 built-in functions were
    // lost: a shape with an sh:sparql constraint then failed at runtime with "Unknown function
    // fn:lower-case" instead of validating. Only reachable through the fat JAR — on a plain
    // classpath the two files are separate resources and both are read.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
}

tasks.build { dependsOn(tasks.shadowJar) }
