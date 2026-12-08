plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    // api: core types (ModelMetadata) appear in BaseRenderCommand's public API,
    // so every converter that subclasses it needs them on the compile classpath.
    api(project(":core"))

    implementation("info.picocli:picocli:${property("picocliVersion")}")
    implementation("org.slf4j:slf4j-api:${property("slf4jVersion")}")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:${property("junitVersion")}")
}

tasks.test {
    useJUnitPlatform()
}
