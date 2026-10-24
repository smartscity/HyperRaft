plugins {
    application
}

dependencies {
    implementation(project(":hyperraft-tools"))
    implementation(project(":hyperraft-client"))
    implementation(project(":hyperraft-server"))
    implementation(project(":hyperraft-transport-aeron"))
    implementation("io.aeron:aeron-driver:1.51.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

application {
    mainClass.set("io.hyperraft.benchmark.BenchmarkMain")
    applicationDefaultJvmArgs = listOf("-Xms1g", "-Xmx1g",
        "-Dbenchmark.gradleVersion=${gradle.gradleVersion}",
        "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED")
}

tasks.test {
    useJUnitPlatform()
}

val benchmarkJvmArgs = listOf(
    "-Xms1g", "-Xmx1g",
    "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
    "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
)

tasks.register<JavaExec>("benchmarkQuick") {
    group = "benchmark"
    description = "Run the real Aeron three-node benchmark smoke scenario."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    args("quick")
    systemProperty("benchmark.gradleVersion", gradle.gradleVersion)
    jvmArgs(benchmarkJvmArgs)
}

tasks.register<JavaExec>("benchmarkBaseline") {
    group = "benchmark"
    description = "Run the full reproducible baseline matrix and 30-minute soak."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    args("baseline")
    systemProperty("benchmark.gradleVersion", gradle.gradleVersion)
    jvmArgs(benchmarkJvmArgs)
}

tasks.register<JavaExec>("benchmarkProbe100") {
    group = "benchmark"
    description = "Run one full-duration 100-Group diagnostic iteration."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    args("probe100")
    systemProperty("benchmark.gradleVersion", gradle.gradleVersion)
    jvmArgs(benchmarkJvmArgs)
}

tasks.register<JavaExec>("benchmarkProbe512") {
    group = "benchmark"
    description = "Run one full-duration 512-inflight overload diagnostic iteration."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    args("probe512")
    systemProperty("benchmark.gradleVersion", gradle.gradleVersion)
    jvmArgs(benchmarkJvmArgs)
}

// The CI scheduler supplies one persisted case; the existing Runner owns all load.
tasks.register<JavaExec>("benchmarkCase") {
    group = "benchmark"
    description = "Run one persisted benchmark case with isolated output and data roots."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    jvmArgs(benchmarkJvmArgs)
    systemProperty("benchmark.gradleVersion", gradle.gradleVersion)
    doFirst {
        args("case", providers.gradleProperty("benchmarkCaseFile").get(),
            providers.gradleProperty("benchmarkOutput").get(),
            providers.gradleProperty("benchmarkData").get())
    }
}

tasks.named<Sync>("installDist") {
    // Refresh provenance even when compilation/distribution content is up-to-date.
    outputs.upToDateWhen { false }
    doLast {
        project.exec {
            commandLine("python3", "-B", rootProject.file("scripts/benchmark/build_stamp.py"),
                destinationDir.absolutePath)
        }
    }
}
