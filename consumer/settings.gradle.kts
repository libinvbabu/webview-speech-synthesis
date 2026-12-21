pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri("../build/repo") } }
            filter {
                includeModule(providers.environmentVariable("WVS_GROUP").orElse("local.example").get(),
                    "webview-speech-synthesis")
            }
        }
        google()
        mavenCentral()
    }
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
rootProject.name = "java-consumer"
