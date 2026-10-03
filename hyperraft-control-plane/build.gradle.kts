dependencies {
    api(project(":hyperraft-core"))
    implementation(project(":hyperraft-client"))
    implementation(project(":hyperraft-transport"))
    implementation(project(":hyperraft-tools"))

    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
