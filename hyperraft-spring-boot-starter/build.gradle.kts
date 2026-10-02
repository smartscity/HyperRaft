dependencies {
    api(project(":hyperraft-server"))
    implementation(project(":hyperraft-discovery"))
    implementation(project(":hyperraft-transport-aeron"))
    implementation("org.springframework.boot:spring-boot-autoconfigure:3.3.6")
    implementation("org.springframework.boot:spring-boot:3.3.6")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testImplementation("io.aeron:aeron-driver:1.51.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
