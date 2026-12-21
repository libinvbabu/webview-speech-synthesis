plugins {
    alias(libs.plugins.library)
    alias(libs.plugins.kotlin)
    `maven-publish`
}

android {
    namespace = "dev.webview.speech"
    if (providers.gradleProperty("realSpeech").isPresent) {
        sourceSets.getByName("androidTest").java.srcDir("src/smoke/java")
    }
    compileSdk = 36
    // The standalone instrumentation APK otherwise inherits minSdk as its target.
    testOptions.targetSdk = 36
    defaultConfig {
        minSdk = 23
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation(libs.webkit)
    testImplementation(libs.junit)
    androidTestImplementation(libs.runner)
    androidTestImplementation(libs.android.junit)
}

publishing {
    repositories { maven { name = "localTest"; url = rootProject.layout.buildDirectory.dir("repo").get().asFile.toURI() } }
    publications {
        register<MavenPublication>("release") {
            groupId = rootProject.group.toString()
            artifactId = "webview-speech-synthesis"
            version = rootProject.version.toString()
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("WebView Speech Synthesis")
                description.set("Web Speech synthesis for trusted Android WebView documents using Android TextToSpeech")
                val homepage = "https://github.com/libinvbabu/webview-speech-synthesis"
                url.set(homepage)
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                scm {
                    url.set(homepage)
                    connection.set("scm:git:$homepage.git")
                    developerConnection.set("scm:git:ssh://git@github.com/libinvbabu/webview-speech-synthesis.git")
                }
                developers {
                    developer {
                        id.set(providers.environmentVariable("WVS_DEVELOPER_ID"))
                        name.set(providers.environmentVariable("WVS_DEVELOPER_NAME")
                            .orElse("WebView Speech Synthesis contributors"))
                        url.set(providers.environmentVariable("WVS_DEVELOPER_URL")
                            .orElse("$homepage/graphs/contributors"))
                    }
                }
            }
        }
    }
}
