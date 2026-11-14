plugins {
    application
}

dependencies {
    implementation(project(":hyperraft-tools"))
    implementation(project(":hyperraft-observability"))
    implementation(project(":hyperraft-client"))
    implementation(project(":hyperraft-server"))
    implementation(project(":hyperraft-transport-aeron"))
    implementation("io.aeron:aeron-driver:1.51.0")
    implementation("com.alipay.sofa:jraft-core:1.4.1")
    implementation("net.bytebuddy:byte-buddy:1.18.3")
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
    // Correctness JFR tests can invoke JRaft's native diagnostics on supported hosts.
    // Retain these test-only files below build, away from source identity checks.
    for (property in listOf("jraft.signal.node.describe.dir", "jraft.signal.node.metrics.dir",
            "jraft.signal.thread.pool.metrics.dir")) {
        systemProperty(property, layout.buildDirectory.dir("test-native-logs").get().asFile.absolutePath)
    }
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

// Comparison-only schema and JMH entrypoint; neither is part of production modules.
val counterSbeGenerator by configurations.creating

dependencies {
    counterSbeGenerator("uk.co.real-logic:sbe-tool:1.39.0")
    implementation("org.openjdk.jmh:jmh-core:1.37")
    annotationProcessor("org.openjdk.jmh:jmh-generator-annprocess:1.37")
}

val generatedCounterSbe = layout.buildDirectory.dir("generated/sources/sbe/main")
val generateCounterSbe by tasks.registering(JavaExec::class) {
    classpath = counterSbeGenerator
    mainClass.set("uk.co.real_logic.sbe.SbeTool")
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    val schema = layout.projectDirectory.file("src/main/sbe/counter.xml")
    val accountSchema = layout.projectDirectory.file("src/main/sbe/account-normal.xml")
    inputs.files(schema, accountSchema)
    outputs.dir(generatedCounterSbe)
    args(schema.asFile.absolutePath, accountSchema.asFile.absolutePath)
    systemProperty("sbe.output.dir", generatedCounterSbe.get().asFile.absolutePath)
    systemProperty("sbe.validation.stop.on.error", "true")
    systemProperty("sbe.validation.warnings.fatal", "true")
    systemProperty("sbe.generate.access.order.checks", "true")
    jvmArgs("--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED")
    doFirst {
        delete(generatedCounterSbe)
    }
}
sourceSets.main {
    java.srcDir(generatedCounterSbe)
    resources.srcDir("src/main/sbe")
}
tasks.compileJava {
    dependsOn(generateCounterSbe)
}

// Explicit JVM-start instrumentation; only the diagnostic profile supplies -javaagent.
tasks.jar {
    manifest.attributes["Premain-Class"] = "io.hyperraft.benchmark.diagnostics.JraftStageAgent"
}

tasks.register<Test>("normalStageTest") {
    description = "Fixed-work native account stage correlation with the opt-in agent."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter {
        includeTestsMatching("*NormalStageTest")
        includeTestsMatching("*StorageReadProbeTest")
    }
    dependsOn(tasks.jar)
    systemProperty("hyperraft.diagnostics", "true")
    systemProperty("benchmark.normalWriteProbes", "true")
    systemProperty("benchmark.replicationProbes", "true")
    systemProperty("benchmark.admissionProbes", "true")
    systemProperty("benchmark.sendPathProbes", "true")
    systemProperty("benchmark.observe", "true")
    for (property in listOf("jraft.signal.node.describe.dir", "jraft.signal.node.metrics.dir",
            "jraft.signal.thread.pool.metrics.dir")) {
        systemProperty(property, layout.buildDirectory.dir("normal-stage-native-logs").get().asFile.absolutePath)
    }
    jvmArgs(benchmarkJvmArgs)
    doFirst { jvmArgs("-javaagent:${tasks.jar.get().archiveFile.get().asFile.absolutePath}") }
}

tasks.register<Test>("singleWriteTest") {
    description = "One native business write after verified empty, converged startup."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    systemProperty("hyperraft.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
    useJUnitPlatform()
    filter {
        includeTestsMatching("*SingleWriteReadinessTest")
        includeTestsMatching("*NormalSingleWriteTest")
        includeTestsMatching("*AtomicWriteProbeTest")
    }
    dependsOn(tasks.jar)
    for (property in listOf("hyperraft.diagnostics", "benchmark.normalWriteProbes",
            "benchmark.replicationProbes", "benchmark.admissionProbes", "benchmark.sendPathProbes",
            "benchmark.observe", "benchmark.alignJraft")) {
        systemProperty(property, "true")
    }
    systemProperty("hyperraft.benchmark.accountHistory", "SHARED")
    systemProperty("benchmark.replication.requests", "1")
    systemProperty("benchmark.atomicWriteProbes", "true")
    for (property in listOf("jraft.signal.node.describe.dir", "jraft.signal.node.metrics.dir",
            "jraft.signal.thread.pool.metrics.dir")) {
        systemProperty(property, layout.buildDirectory.dir("single-write-native-logs").get().asFile.absolutePath)
    }
    jvmArgs(benchmarkJvmArgs)
    doFirst { jvmArgs("-javaagent:${tasks.jar.get().archiveFile.get().asFile.absolutePath}") }
}
