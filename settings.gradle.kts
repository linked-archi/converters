// Java toolchain
//
// The modules request a Java 25 toolchain (RDF4J 6.x is compiled for Java 25). Gradle
// resolves it from the JDKs installed on the machine and fails with a clear message if none
// matches, rather than silently downloading one — a build should not fetch a JDK over the
// network unless that is asked for explicitly.
//
// If you would rather Gradle provision the JDK for you, apply the foojay resolver here and
// enable auto-download in gradle.properties:
//
//   plugins {
//       id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
//   }
//
// See gradle.properties for the auto-detect / auto-download switches, and the README for
// what to do when Gradle cannot find a JDK you know is installed.

rootProject.name = "linked-archi-converters"

include(
    "core",
    "svg-core",
    "converter-archimate",
    "converter-bpmn",
    "converter-plantuml",
    "converter-structurizr",
    "converter-backstage",
    "converter-leanix",
    // Fetches LeanIX fact sheets over GraphQL into a canonical export. Not a converter: it
    // produces no RDF, and it is separate so that pulling and converting fail, and are scheduled,
    // independently. See leanix-pull/src/main/kotlin/.../Main.kt.
    "leanix-pull",
    // Fetches catalog-info.yaml from the repositories a manifest names, and records the commit each
    // one came from. Also not a converter. Separate for the same reasons as leanix-pull, plus one of
    // its own: the commit a pulled file came from is knowable only at the moment of the request, so
    // whatever makes the request has to write it down. See backstage-pull/src/main/kotlin/.../Main.kt.
    "backstage-pull",
    // Executable specifications: Gherkin features describing the CLI contract, run against
    // the built fat JARs. Ships no production code.
    "spec"
)
