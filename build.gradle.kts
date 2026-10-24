val releasePom = javax.xml.parsers.DocumentBuilderFactory.newInstance()
    .newDocumentBuilder().parse(rootProject.file("pom.xml"))
val releaseVersion = releasePom.documentElement.getElementsByTagName("version").item(0).textContent
val junitVersion = releasePom.documentElement.getElementsByTagName("junit.version").item(0).textContent

allprojects {
    group = "com.smartscity"
    version = releaseVersion

    repositories {
        mavenLocal()
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java-library")

    dependencies {
        "testImplementation"(platform("org.junit:junit-bom:$junitVersion"))
        "compileOnly"("org.projectlombok:lombok:1.18.48")
        "annotationProcessor"("org.projectlombok:lombok:1.18.48")
        "testCompileOnly"("org.projectlombok:lombok:1.18.48")
        "testAnnotationProcessor"("org.projectlombok:lombok:1.18.48")
    }

    configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(21)
    }

    tasks.withType<Test>().configureEach {
        jvmArgs(
            "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
            "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
        )
    }
}
