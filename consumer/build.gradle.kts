plugins { alias(libs.plugins.application) }
android {
    namespace = "dev.webview.consumer"
    compileSdk = 36
    defaultConfig {
        minSdk = 23
        targetSdk = 36
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
dependencies {
    val speechGroup = providers.environmentVariable("WVS_GROUP").orElse("local.example").get()
    implementation("$speechGroup:webview-speech-synthesis:${libs.versions.speech.get()}")
}
