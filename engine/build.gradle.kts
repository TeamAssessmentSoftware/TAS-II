plugins {
    id("sa.java-conventions")
}

val lwjglNatives = listOf(
    "natives-linux", "natives-linux-arm64",
    "natives-windows", "natives-windows-arm64",
    "natives-macos", "natives-macos-arm64",
)

dependencies {
    api(project(":core"))
    implementation(libs.slf4j.api)
    implementation(libs.joml)
    implementation(platform(libs.lwjgl.bom))
    implementation(libs.lwjgl)
    implementation(libs.lwjgl.opengl)
    implementation(libs.lwjgl.egl)
    for (n in lwjglNatives) {
        runtimeOnly(variantOf(libs.lwjgl) { classifier(n) })
        runtimeOnly(variantOf(libs.lwjgl.opengl) { classifier(n) })
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("sa.native.dir", rootProject.layout.projectDirectory.dir("native/build/out").asFile.absolutePath)
    systemProperty("sa.it", System.getProperty("sa.it", "false"))
    systemProperty("sa.it.out", layout.buildDirectory.dir("it").get().asFile.absolutePath)
    systemProperty("org.slf4j.simpleLogger.defaultLogLevel", System.getProperty("sa.log", "info"))
    testLogging.showStandardStreams = true
}

dependencies {
    testRuntimeOnly(libs.slf4j.simple)
}
