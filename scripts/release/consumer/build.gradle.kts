plugins { application }
java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }
repositories {
    exclusiveContent {
        forRepository {
            maven {
                name = "CentralPortalSnapshots"
                url = uri("https://central.sonatype.com/repository/maven-snapshots/")
                mavenContent { snapshotsOnly() }
            }
        }
        filter { includeGroup("com.smartscity") }
    }
    mavenCentral()
}
dependencies {
    implementation("com.smartscity:hyperraft-client:SNAPSHOT_VERSION")
    implementation("com.smartscity:hyperraft-server:SNAPSHOT_VERSION")
    implementation("com.smartscity:hyperraft-spring-boot-starter:SNAPSHOT_VERSION")
    implementation("com.smartscity:hyperraft-control-plane:SNAPSHOT_VERSION")
}
application {
    mainClass.set("example.SnapshotConsumer")
    applicationDefaultJvmArgs = listOf("--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED", "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED")
}
