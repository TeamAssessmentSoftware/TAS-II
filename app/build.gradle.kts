plugins {
    id("sa.java-conventions")
    application
}

dependencies {
    implementation(project(":core"))
    implementation(project(":net"))
    implementation(project(":engine"))
    implementation(libs.flatlaf)
    implementation(libs.flatlaf.extras)
    implementation(libs.jsvg)
    implementation(libs.slf4j.api)
    implementation(libs.gson)
    runtimeOnly(libs.slf4j.simple)
    testImplementation(libs.archunit)
}

// where the native shim lands after `native/build.sh`
val nativeDir = rootProject.layout.projectDirectory.dir("native/build/out")

application {
    mainClass = "sa.app.Main"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

tasks.named<JavaExec>("run") {
    systemProperty("sa.native.dir", nativeDir.asFile.absolutePath)
    // pass -Dsa.* given to Gradle through to the app
    System.getProperties().stringPropertyNames().filter { it.startsWith("sa.") }
        .forEach { systemProperty(it, System.getProperty(it)) }
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
}

tasks.withType<Test>().configureEach {
    systemProperty("sa.native.dir", nativeDir.asFile.absolutePath)
}

// Builds the Linux .deb (./gradlew :app:packageDeb) that installs TAS II to /opt/tas-ii with its own
// Java runtime, the native shim and a menu entry; the shim sits beside the jars, found through sa.native.dir
val jpackageInput = layout.buildDirectory.dir("jpackage/input")
val stageJpackage by tasks.registering(Sync::class) {
    dependsOn(tasks.named("installDist"))
    from(layout.buildDirectory.dir("install/app/lib"))
    from(nativeDir) { include("*sa_cesium*") }
    into(jpackageInput)
}

val packageDeb by tasks.registering(Exec::class) {
    dependsOn(stageJpackage)
    val out = layout.buildDirectory.dir("package").get().asFile
    val jdk = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
        .get().metadata.installationPath.asFile
    val appVersion = project.version.toString()
    doFirst {
        if (!nativeDir.asFile.resolve(System.mapLibraryName("sa_cesium")).isFile) {
            throw GradleException("build the native shim first: native/build.sh")
        }
        out.deleteRecursively()
        out.mkdirs()
    }
    commandLine(
        jdk.resolve("bin/jpackage").absolutePath, "--type", "deb", "--dest", out.absolutePath,
        "--name", "tas-ii", "--app-version", appVersion,
        "--vendor", "Team Assessment Software", "--description", "TAK client",
        "--input", jpackageInput.get().asFile.absolutePath,
        "--main-jar", "app-$appVersion.jar", "--main-class", "sa.app.Main",
        "--java-options", "--enable-native-access=ALL-UNNAMED",
        "--java-options", "--sun-misc-unsafe-memory-access=allow",
        "--java-options", "-Dsa.native.dir=\$APPDIR",
        "--icon", rootProject.file("packaging/linux/tas-ii.png").absolutePath,
        // tas-ii.desktop here replaces jpackage's own, which would name the menu entry "tas-ii"
        "--resource-dir", rootProject.file("packaging/linux").absolutePath,
        "--linux-shortcut", "--linux-menu-group", "Network;Geography;",
        "--linux-app-category", "net", "--linux-deb-maintainer", "grangedevgroup@gmail.com",
    )
}
