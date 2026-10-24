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
    inputs.file(rootProject.file("docs/04-Module-Architecture/13-Package-Map.md"))
    inputs.file(rootProject.file("settings.gradle.kts"))
    inputs.files(rootProject.subprojects.map { it.buildFile })
}
