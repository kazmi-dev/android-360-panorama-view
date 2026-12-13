plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

group = property("library.group").toString()
version = property("library.version").toString()

android {
    namespace = "com.kazmi.dev.android360.panorama.xml"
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "panorama-xml"
                pom {
                    name.set("Panorama XML")
                    description.set("Interactive 360 degree panorama viewer for Android XML views.")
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
