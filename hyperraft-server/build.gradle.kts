dependencies {
    api(project(":hyperraft-core"))
    api(project(":hyperraft-runtime"))
    api(project(":hyperraft-discovery"))
    api(project(":hyperraft-storage"))
    api(project(":hyperraft-transport"))
    implementation(project(":hyperraft-transport-aeron"))
}
