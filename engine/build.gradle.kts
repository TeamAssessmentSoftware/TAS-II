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
