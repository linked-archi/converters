plugins {
    kotlin("jvm") version "2.3.0" apply false
    id("com.gradleup.shadow") version "9.3.1" apply false
    distribution
}

allprojects {
    group = "archi.linked"
    // Set in gradle.properties (converterVersion) so the tarball name, the JAR
    // manifests and therefore every CLI's --version all agree.
    version = property("converterVersion") as String

    repositories {
        mavenCentral()
    }
}

subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25)
        }
    }

    tasks.withType<Jar>().matching { it.name == "shadowJar" }.configureEach {
        into("META-INF/linked-archi-converters") {
            from(rootProject.files("LICENSE", "NOTICE"))
            into("third-party") {
                from(rootProject.file("third-party"))
            }
        }
    }
}

// ── Distribution: single package with all converter JARs + wrapper scripts ──
//
// Build with:   ./gradlew distTar   (or distZip)
// Output:       build/distributions/linked-archi-converters-<version>.tar and .zip
//
// Contents:
//   linked-archi-converters-<version>/
//   ├── bin/                          Shell wrapper scripts
//   │   ├── archimate2linkedarchi
//   │   ├── bpmn2linkedarchi
//   │   ├── plantuml2linkedarchi
//   │   ├── structurizr2linkedarchi
//   │   ├── backstage2linkedarchi
//   │   ├── leanix2linkedarchi
//   │   ├── leanix-pull
//   │   └── backstage-pull
//   └── lib/                          Fat JARs
//       ├── archimate2linkedarchi.jar
//       ├── bpmn2linkedarchi.jar
//       ├── plantuml2linkedarchi.jar
//       ├── structurizr2linkedarchi.jar
//       ├── backstage2linkedarchi.jar
//       ├── leanix2linkedarchi.jar
//       ├── leanix-pull.jar
//       └── backstage-pull.jar
//
// Usage (after extracting):
//   export PATH="$PWD/linked-archi-converters-1.2.0/bin:$PATH"
//   bpmn2linkedarchi convert process.bpmn --base-iri https://example.org/la/ -o out.trig

// Every module that ships an executable JAR. Named for what they have in common rather than
// "converters", because `leanix-pull` is not one: it fetches a LeanIX workspace into an export file
// and produces no RDF. It ships here because it is half of one pipeline, and shipping the two
// halves separately would let their versions drift apart.
val distributedJars = mapOf(
    "converter-archimate" to "archimate2linkedarchi.jar",
    "converter-bpmn" to "bpmn2linkedarchi.jar",
    "converter-plantuml" to "plantuml2linkedarchi.jar",
    "converter-structurizr" to "structurizr2linkedarchi.jar",
    "converter-backstage" to "backstage2linkedarchi.jar",
    "converter-leanix" to "leanix2linkedarchi.jar",
    "leanix-pull" to "leanix-pull.jar",
    "backstage-pull" to "backstage-pull.jar",
)

distributions {
    main {
        distributionBaseName.set("linked-archi-converters")
        contents {
            from("LICENSE", "NOTICE")
            into("third-party") {
                from("third-party")
            }
            into("lib") {
                distributedJars.forEach { (module, jar) ->
                    from(project(":$module").layout.buildDirectory.file("libs/$jar"))
                }
            }
            into("bin") {
                from("dist/bin")
                // Wrapper scripts must stay executable in the distribution archive.
                filePermissions { unix("755") }
            }
            into("config") {
                from("playground/config")
                include("*.yml")
            }
            into("docs") {
                from("docs/converters")
                from("docs/config")
                from("docs/ci-usage.md")
            }
        }
    }
}

listOf("distTar", "distZip", "installDist").forEach { taskName ->
    tasks.named(taskName) {
        dependsOn(distributedJars.keys.map { ":$it:shadowJar" })
    }
}
