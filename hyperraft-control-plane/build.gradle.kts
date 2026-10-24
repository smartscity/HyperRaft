dependencies {
    api(project(":hyperraft-core"))
    implementation(project(":hyperraft-client"))
    implementation(project(":hyperraft-transport"))
    implementation(project(":hyperraft-tools"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")

    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
