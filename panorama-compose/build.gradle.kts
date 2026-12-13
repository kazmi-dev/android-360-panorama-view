plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
    alias(libs.plugins.kotlin.compose)
}

group = property("library.group").toString()
version = property("library.version").toString()

android {
    namespace = "com.kazmi.dev.android360.panorama.compose"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 29
    }
    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    api(project(":panorama-xml"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "panorama-compose"
                pom {
                    name.set("Panorama Compose")
                    description.set("Interactive 360 degree panorama viewer for Jetpack Compose.")
                    url.set("https://github.com/kazmi-dev/android-360-panorama-view")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://opensource.org/licenses/MIT")
                        }
                    }
                    developers {
                        developer {
                            id.set("kazmi-dev")
                            name.set("Kazmi Dev")
                        }
                    }
                    scm {
                        url.set("https://github.com/kazmi-dev/android-360-panorama-view")
                        connection.set("scm:git:https://github.com/kazmi-dev/android-360-panorama-view.git")
                    }
                }
            }
        }
    }
}
