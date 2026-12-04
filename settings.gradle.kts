rootProject.name = "tas2"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include("api", "core", "net")

// The app needs the map engine, which is not in the public source.
if (file("engine").isDirectory) {
    include("engine", "app", "plugins:uas")
}
