dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
    api(project(":hyperraft-transport"))
    api(project(":hyperraft-observability"))
    implementation("io.aeron:aeron-client:1.51.0")
    implementation("io.aeron:aeron-driver:1.51.0")
}

tasks.test {
    useJUnitPlatform()
}
