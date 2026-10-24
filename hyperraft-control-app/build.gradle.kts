plugins {
    application
}

dependencies {
    implementation(project(":hyperraft-control-plane"))
    implementation(project(":hyperraft-client"))
    implementation(project(":hyperraft-discovery"))
    implementation(project(":hyperraft-transport-aeron"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.7")

    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

application {
    mainClass.set("io.hyperraft.control.app.ControlLauncher")
}

tasks.test {
    useJUnitPlatform()
}
