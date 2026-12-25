plugins {
    kotlin("jvm")
    application
    id("com.gradleup.shadow")
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass.set("archi.linked.converter.plantuml.MainKt")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":svg-core"))

    // CLI (needed for annotations in this module's commands)
    implementation("info.picocli:picocli:${property("picocliVersion")}")

    // RDF4J (transitive from core, but needed for direct use of ValueFactory etc.)
    implementation(platform("org.eclipse.rdf4j:rdf4j-bom:${property("rdf4jVersion")}"))
    implementation("org.eclipse.rdf4j:rdf4j-model")

    // PlantUML JVM library (MIT licence). Versions before 1.2026.0, and 1.2026.4 to 1.2026.8, can write a
    // script link into the SVG of an @startdot diagram (GHSA-hrvf-g648-rf3m).
    implementation("net.sourceforge.plantuml:plantuml-mit:1.2026.0")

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
    archiveBaseName.set("plantuml2linkedarchi")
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
