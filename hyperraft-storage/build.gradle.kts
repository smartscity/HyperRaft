dependencies {
    implementation(project(":hyperraft-tools"))
    api(project(":hyperraft-core"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("hyperraft.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
}
