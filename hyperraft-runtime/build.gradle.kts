dependencies {
    implementation(project(":hyperraft-tools"))
    api(project(":hyperraft-core"))
    api(project(":hyperraft-consensus"))
    api(project(":hyperraft-replication"))
    implementation(project(":hyperraft-storage"))
    api(project(":hyperraft-observability"))
    implementation(project(":hyperraft-transport"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
