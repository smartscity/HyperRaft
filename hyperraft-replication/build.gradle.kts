dependencies {
    api(project(":hyperraft-core"))
    implementation(project(":hyperraft-consensus"))
    implementation(project(":hyperraft-storage"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
}
