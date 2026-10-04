dependencies {
    api(project(":hyperraft-observability"))
    implementation(project(":hyperraft-tools"))
    api(project(":hyperraft-core"))
    api(project(":hyperraft-runtime"))
    api(project(":hyperraft-discovery"))
    api(project(":hyperraft-storage"))
    api(project(":hyperraft-transport"))
    implementation(project(":hyperraft-transport-aeron"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
