dependencies {
    api(project(":hyperraft-core"))
    api(project(":hyperraft-consensus"))
    api(project(":hyperraft-replication"))
    implementation(project(":hyperraft-storage"))
    implementation(project(":hyperraft-transport"))
}
