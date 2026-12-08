plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    // RDF4J (BOM for version alignment)
    api(platform("org.eclipse.rdf4j:rdf4j-bom:${property("rdf4jVersion")}"))
    api("org.eclipse.rdf4j:rdf4j-model")
    api("org.eclipse.rdf4j:rdf4j-rio-api")
    implementation("org.eclipse.rdf4j:rdf4j-rio-turtle")
    implementation("org.eclipse.rdf4j:rdf4j-rio-trig")
    implementation("org.eclipse.rdf4j:rdf4j-rio-rdfxml")
    implementation("org.eclipse.rdf4j:rdf4j-rio-ntriples")
    // N-Quads is a separate artifact from N-Triples even though it is the same syntax plus a graph
    // term, and it is the only line-based format that keeps named graphs.
    implementation("org.eclipse.rdf4j:rdf4j-rio-nquads")
    implementation("org.eclipse.rdf4j:rdf4j-rio-jsonld")

    // SHACL validation engine (shared by every converter's `validate` command)
    api("org.eclipse.rdf4j:rdf4j-shacl")
    api("org.eclipse.rdf4j:rdf4j-sail-memory")
    api("org.eclipse.rdf4j:rdf4j-repository-sail")

    // CLI
    implementation("info.picocli:picocli:${property("picocliVersion")}")

    // YAML type-mapping
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")

    // Logging
    implementation("org.slf4j:slf4j-api:${property("slf4jVersion")}")

    // Test
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:${property("junitVersion")}")
    testImplementation("org.junit.jupiter:junit-jupiter-params:${property("junitVersion")}")
}

tasks.test {
    useJUnitPlatform()
}
