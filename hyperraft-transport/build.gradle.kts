plugins {
    `java-test-fixtures`
}

val sbeGenerator by configurations.creating

dependencies {
    implementation(project(":hyperraft-tools"))
    api(project(":hyperraft-core"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")
    api("org.agrona:agrona:2.5.0")
    sbeGenerator("uk.co.real-logic:sbe-tool:1.39.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

val generatedSbeFixtures = layout.buildDirectory.dir("generated/sources/sbe/testFixtures")
val generateSbeFixtures by tasks.registering(JavaExec::class) {
    classpath = sbeGenerator
    mainClass.set("uk.co.real_logic.sbe.SbeTool")
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    val schema = layout.projectDirectory.file("src/testFixtures/sbe/account.xml")
    inputs.file(schema)
    outputs.dir(generatedSbeFixtures)
    args(schema.asFile.absolutePath)
    systemProperty("sbe.output.dir", generatedSbeFixtures.get().asFile.absolutePath)
    systemProperty("sbe.validation.stop.on.error", "true")
    systemProperty("sbe.validation.warnings.fatal", "true")
    systemProperty("sbe.generate.access.order.checks", "true")
    jvmArgs("--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED")
    doFirst {
        delete(generatedSbeFixtures)
    }
}

sourceSets.named("testFixtures") {
    java.srcDir(generatedSbeFixtures)
}

tasks.named("compileTestFixturesJava") {
    dependsOn(generateSbeFixtures)
}

tasks.test {
    useJUnitPlatform()
}
