plugins {
    kotlin("jvm")
    application
    id("com.gradleup.shadow")
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass.set("archi.linked.converter.archimate.MainKt")
}

dependencies {
    implementation(project(":core"))

    // CLI (needed for annotations in this module's commands)
    implementation("info.picocli:picocli:${property("picocliVersion")}")

    // RDF4J extras for SHACL validation
    implementation(platform("org.eclipse.rdf4j:rdf4j-bom:${property("rdf4jVersion")}"))
    implementation("org.eclipse.rdf4j:rdf4j-model")
    implementation("org.eclipse.rdf4j:rdf4j-rio-api")
    implementation("org.eclipse.rdf4j:rdf4j-rio-turtle")
    implementation("org.eclipse.rdf4j:rdf4j-rio-trig")
    implementation("org.eclipse.rdf4j:rdf4j-rio-rdfxml")
    implementation("org.eclipse.rdf4j:rdf4j-rio-ntriples")
    // N-Quads: a separate artifact from N-Triples, and needed here as well as in `core` because this
    // emitter registers the writer factories programmatically rather than relying on the service files.
    implementation("org.eclipse.rdf4j:rdf4j-rio-nquads")
    implementation("org.eclipse.rdf4j:rdf4j-rio-jsonld")
    implementation("org.eclipse.rdf4j:rdf4j-shacl")
    implementation("org.eclipse.rdf4j:rdf4j-sail-memory")
    implementation("org.eclipse.rdf4j:rdf4j-repository-sail")

    // YAML
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")

    runtimeOnly("ch.qos.logback:logback-classic:${property("logbackVersion")}")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:${property("junitVersion")}")
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<Jar>().configureEach {
    manifest {
        attributes(
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version
        )
    }
}

tasks.shadowJar {
    archiveBaseName.set("archimate2linkedarchi")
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

tasks.build {
    dependsOn(tasks.shadowJar)
}
