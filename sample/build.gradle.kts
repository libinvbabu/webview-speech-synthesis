plugins {
    alias(libs.plugins.application)
    alias(libs.plugins.kotlin)
}
android {
    namespace = "dev.webview.sample"
    compileSdk = 36
    defaultConfig {
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = libs.versions.speech.get()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":library"))
    implementation(libs.webkit)
}
