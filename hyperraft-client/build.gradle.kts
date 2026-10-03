dependencies {
    implementation(project(":hyperraft-tools"))
    api(project(":hyperraft-core"))
    api(project(":hyperraft-discovery"))
    api(project(":hyperraft-transport"))
    api(project(":hyperraft-transport-aeron"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
