rootProject.name = "tas2"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include("api", "core", "net", "engine", "app", "plugins:uas")
