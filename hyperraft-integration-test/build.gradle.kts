dependencies {
    testImplementation(project(":hyperraft-tools"))
    testImplementation(project(":hyperraft-spring-boot-starter"))
    testImplementation(project(":hyperraft-client"))
    testImplementation(project(":hyperraft-control-plane"))
    testImplementation(project(":hyperraft-control-app"))
    testImplementation(project(":hyperraft-transport-aeron"))
    testImplementation(testFixtures(project(":hyperraft-transport")))
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")
    testImplementation("io.aeron:aeron-driver:1.51.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("hyperraft.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
}

// Explicit cross-stack correctness check; normal Java builds require no Node runtime.
tasks.register<Test>("operationsAcceptance") {
    description = "Verifies the built MGT proxy, TLS Control API, real Aeron and exporters"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter.includeTestsMatching("*ControlAdminAeronAcceptanceTest")
    outputs.upToDateWhen { false }
    systemProperty("hyperraft.mgt.root", rootProject.file("hyperraft-mgt").absolutePath)
    systemProperty("hyperraft.acceptance.output",
        layout.buildDirectory.dir("operations-acceptance").get().asFile.absolutePath)
    systemProperty("hyperraft.mgt.browserSeconds",
        providers.gradleProperty("mgtBrowserSeconds").getOrElse("0"))
    val node = providers.gradleProperty("mgtNode")
    doFirst {
        require(node.isPresent) { "operationsAcceptance requires -PmgtNode=/absolute/path/to/node" }
        systemProperty("hyperraft.mgt.node", node.get())
    }
}

tasks.register<Test>("leadershipAcceptance") {
    description = "Verifies Control process crash recovery with an optional real MGT review"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter.includeTestsMatching("*LeadershipControlProcessAcceptanceTest")
    outputs.upToDateWhen { false }
    systemProperty("hyperraft.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
    systemProperty("hyperraft.mgt.root", rootProject.file("hyperraft-mgt").absolutePath)
    systemProperty("hyperraft.acceptance.output",
        layout.buildDirectory.dir("leadership-acceptance").get().asFile.absolutePath)
    systemProperty("hyperraft.mgt.browserSeconds",
        providers.gradleProperty("mgtBrowserSeconds").getOrElse("0"))
    val node = providers.gradleProperty("mgtNode")
    doFirst {
        require(node.isPresent) { "leadershipAcceptance requires -PmgtNode=/absolute/path/to/node" }
        systemProperty("hyperraft.mgt.node", node.get())
    }
}


tasks.register<Test>("rebalanceAcceptance") {
    description = "Verifies saved Rebalance plans through TLS Control process recovery and built MGT"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter.includeTestsMatching("*RebalanceControlProcessAcceptanceTest")
    outputs.upToDateWhen { false }
    systemProperty("hyperraft.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
    systemProperty("hyperraft.mgt.root", rootProject.file("hyperraft-mgt").absolutePath)
    systemProperty("hyperraft.acceptance.output",
        layout.buildDirectory.dir("rebalance-acceptance").get().asFile.absolutePath)
    systemProperty("hyperraft.mgt.browserSeconds",
        providers.gradleProperty("mgtBrowserSeconds").getOrElse("0"))
    val node = providers.gradleProperty("mgtNode")
    doFirst {
        require(node.isPresent) { "rebalanceAcceptance requires -PmgtNode=/absolute/path/to/node" }
        systemProperty("hyperraft.mgt.node", node.get())
    }
}
