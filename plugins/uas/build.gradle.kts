plugins {
    id("sa.java-conventions")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.jserialcomm)
    testImplementation(project(":api"))
    testImplementation(libs.gson)
}

// The plugin jar that ships in TAS II's plugins folder.
tasks.jar {
    archiveBaseName = "tas-ii-uas"
    manifest { attributes("Implementation-Version" to project.version.toString()) }
}
