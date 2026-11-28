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

// Product.VERSION reads this, so the SA beacon and About show the real version instead of "dev"
tasks.jar {
    manifest { attributes("Implementation-Version" to project.version.toString()) }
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

// Builds every Linux package (./gradlew :app:packageLinux): .deb, .rpm, pacman, AppImage and .tar.gz
// into app/build/package. Needs the portable shim from native/build-portable.sh; see packaging/linux/build.sh
tasks.register<Exec>("packageLinux") {
    dependsOn(tasks.named("installDist"))
    commandLine(rootProject.file("packaging/linux/build.sh").absolutePath)
}
