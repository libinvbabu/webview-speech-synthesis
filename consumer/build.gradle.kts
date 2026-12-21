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
    implementation("local.example:webview-speech-synthesis:0.1.0-local")
}
