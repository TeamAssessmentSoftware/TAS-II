plugins {
    id("sa.java-conventions")
}

dependencies {
    api(project(":core"))
    implementation(libs.slf4j.api)
    testImplementation(libs.gson)
}
