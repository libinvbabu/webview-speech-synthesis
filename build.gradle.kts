plugins {
    alias(libs.plugins.application) apply false
    alias(libs.plugins.library) apply false
    alias(libs.plugins.kotlin) apply false
}

val candidateGroup = providers.environmentVariable("WVS_GROUP").orElse("local.example").get()
require(candidateGroup.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+"))) {
    "WVS_GROUP must be a dotted Java package"
}
group = candidateGroup
version = libs.versions.speech.get()

tasks.register<Zip>("bundleLocalRepository") {
    dependsOn(":library:publishReleasePublicationToLocalTestRepository")
    // Select the exact publication even if the host built other groups or versions.
    val artifact = "webview-speech-synthesis"
    val path = "${candidateGroup.replace('.', '/')}/$artifact/${project.version}/$artifact-${project.version}"
    from(layout.buildDirectory.dir("repo")) {
        for (suffix in listOf(".aar", ".module", ".pom", "-sources.jar", "-javadoc.jar")) {
            for (digest in listOf("", ".md5", ".sha1", ".sha256", ".sha512")) {
                include(path + suffix + digest)
            }
        }
        includeEmptyDirs = false
    }
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    archiveFileName.set("webview-speech-synthesis-local-maven.zip")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
