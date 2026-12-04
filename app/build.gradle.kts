plugins {
    id("sa.java-conventions")
    application
}

dependencies {
    implementation(project(":api"))
    implementation(project(":core"))
    implementation(project(":net"))
    implementation(project(":engine"))
    implementation(libs.flatlaf)
    implementation(libs.flatlaf.extras)
    implementation(libs.jsvg)
    implementation(libs.slf4j.api)
    implementation(libs.gson)
    implementation(libs.jserialcomm)
    implementation(libs.sqlite)
    runtimeOnly(libs.slf4j.simple)
    testImplementation(libs.archunit)
}

// Native shim build output.
val nativeDir = rootProject.layout.projectDirectory.dir("native/build/out")

application {
    mainClass = "sa.app.Main"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

// Stamps the version into the jar for About and the SA beacon.
tasks.jar {
    manifest { attributes("Implementation-Version" to project.version.toString()) }
}

tasks.named<JavaExec>("run") {
    systemProperty("sa.native.dir", nativeDir.asFile.absolutePath)
    // Passes -Dsa.* properties through to the app.
    System.getProperties().stringPropertyNames().filter { it.startsWith("sa.") }
        .forEach { systemProperty(it, System.getProperty(it)) }
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
}

tasks.withType<Test>().configureEach {
    systemProperty("sa.native.dir", nativeDir.asFile.absolutePath)
}

// Plugins that ship with TAS II, kept off the class path in their own folder.
val bundledPlugins: Configuration by configurations.creating {
    isTransitive = false
}
dependencies {
    bundledPlugins(project(":plugins:uas"))
}
distributions {
    main {
        contents {
            into("lib/plugins") {
                from(bundledPlugins)
            }
        }
    }
}

// Builds all the Linux packages.
tasks.register<Exec>("packageLinux") {
    dependsOn(tasks.named("installDist"))
    commandLine(rootProject.file("packaging/linux/build.sh").absolutePath)
}
