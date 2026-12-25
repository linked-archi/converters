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

    // The RDF4J BOM sets these libraries to versions with published security advisories. The constraints, and the
    // brotli4j BOM after them, raise each one to a version with the fixes; because() names the advisories.
    // Every tool depends on this module, and "api" passes the constraints on to them, so all eight JARs bundle these
    // versions. Gradle takes the higher version because platform() imports the RDF4J BOM; enforcedPlatform() would
    // not allow it. The versions are in gradle.properties.
    constraints {
        api("tools.jackson.core:jackson-core:${property("jackson3Version")}") {
            because(
                "GHSA-649p-m576-vr99, GHSA-7hhh-6rmp-j9qf, GHSA-p6pp-m3f8-5c89, GHSA-qfgh-52x5-cx93, " +
                    "GHSA-vvjm-vc27-799r"
            )
        }
        api("tools.jackson.core:jackson-databind:${property("jackson3Version")}") {
            because(
                "GHSA-5gvw-p9qm-jgwh, GHSA-6rrf-47c2-6jh9, GHSA-cxp5-3px4-pw24, GHSA-gx83-3vf8-gh7j, " +
                    "GHSA-m8xf-2cr7-77ph, GHSA-q4xh-88c3-wmh7, GHSA-vvgp-rfg2-7rr6, GHSA-wjgm-6hv5-3cvf, " +
                    "GHSA-wv8q-qhhj-9h54, GHSA-wvjw-39xc-4jxc"
            )
        }
        // RDF4J's JSON-LD module brings in Jackson 2 beside Jackson 3.
        api("com.fasterxml.jackson.core:jackson-core:${property("jackson2Version")}") {
            because("GHSA-649p-m576-vr99, GHSA-7hhh-6rmp-j9qf, GHSA-p6pp-m3f8-5c89, GHSA-qfgh-52x5-cx93")
        }
        api("org.apache.httpcomponents.client5:httpclient5:${property("httpclient5Version")}") {
            because("GHSA-72q8-9rgw-5g6j, GHSA-hjcp-jmpx-g3qm")
        }
        api("com.google.guava:guava:${property("guavaVersion")}") {
            because("GHSA-v5x9-67m3-7m56, GHSA-xxph-c9ww-hj94")
        }
        api("com.github.luben:zstd-jni:${property("zstdJniVersion")}") {
            because(
                "GHSA-5p5w-hg9r-gx2p, GHSA-6mmm-m5x8-3f7x, GHSA-779h-x4xj-2f4f, GHSA-825q-6m8w-vrfg, " +
                    "GHSA-85xc-g9hc-ph9j, GHSA-8hfr-vm4w-9gfg, GHSA-8w96-r9r5-4j3r, GHSA-c62c-wjcx-gjxx, " +
                    "GHSA-cxw8-j6xv-42hc, GHSA-fh94-9rh7-3mwc, GHSA-gr85-4c6v-vhc8, GHSA-grxr-jpr2-94j9, " +
                    "GHSA-h5m7-4hv9-cvp3, GHSA-j5r9-m7fw-rc62, GHSA-pr6c-c2f2-pxrx, GHSA-v978-3rf5-3qqw, " +
                    "GHSA-vmf7-8r55-92mq"
            )
        }
    }
    // The brotli4j BOM raises brotli4j together with its native libraries.
    api(platform("com.aayushatharva.brotli4j:brotli4j-bom:${property("brotli4jVersion")}")) {
        because("GHSA-x524-jrqf-vwq6")
    }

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
