plugins {
    alias(libs.plugins.application) apply false
    alias(libs.plugins.library) apply false
    alias(libs.plugins.kotlin) apply false
}

tasks.register<Zip>("bundleLocalRepository") {
    dependsOn(":library:publishReleasePublicationToLocalTestRepository")
    from(layout.buildDirectory.dir("repo"))
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    archiveFileName.set("webview-speech-synthesis-local-maven.zip")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
