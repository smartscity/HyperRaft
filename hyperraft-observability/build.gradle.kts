dependencies {
    api(project(":hyperraft-core"))
    implementation(project(":hyperraft-tools"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")
    implementation("io.micrometer:micrometer-core:1.16.0")
    implementation("io.micrometer:micrometer-registry-prometheus:1.16.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
