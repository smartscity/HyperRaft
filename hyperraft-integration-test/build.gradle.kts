dependencies {
    testImplementation(project(":hyperraft-tools"))
    testImplementation(project(":hyperraft-spring-boot-starter"))
    testImplementation(project(":hyperraft-client"))
    testImplementation(project(":hyperraft-control-plane"))
    testImplementation(project(":hyperraft-transport-aeron"))
    testImplementation(testFixtures(project(":hyperraft-transport")))
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")
    testImplementation("io.aeron:aeron-driver:1.51.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
