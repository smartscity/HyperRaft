dependencies {
    api(project(":hyperraft-server"))
    implementation(project(":hyperraft-discovery"))
    implementation(project(":hyperraft-transport-aeron"))
    implementation("org.springframework.boot:spring-boot-autoconfigure:3.3.6")
    implementation("org.springframework.boot:spring-boot:3.3.6")
    runtimeOnly("org.yaml:snakeyaml:2.2")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testImplementation("io.aeron:aeron-driver:1.51.0")
    testImplementation(project(":hyperraft-client"))
    testImplementation(testFixtures(project(":hyperraft-transport")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
