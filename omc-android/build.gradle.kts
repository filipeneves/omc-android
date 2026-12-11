plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

description = "Open Manga Chapter (.omc) for Android: render pages onto a Canvas, embedded fonts and a ready-made page View."

android {
    namespace = "io.github.filipeneves.omc.android"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = false
        targetSdk = 37
    }

    testOptions {
        targetSdk = 37
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("java.awt.headless", "true") }
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    explicitApi()
}

dependencies {
    api(project(":omc-core"))

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                artifactId = "omc-android"
                from(components["release"])
                pom {
                    name.set("omc-android")
                    description.set(project.description)
                    url.set("https://github.com/filipeneves/omc-android")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://opensource.org/licenses/MIT")
                        }
                    }
                    developers {
                        developer {
                            id.set("filipeneves")
                            name.set("Filipe Neves")
                            email.set("me@filipeneves.net")
                        }
                    }
                    scm {
                        url.set("https://github.com/filipeneves/omc-android")
                        connection.set("scm:git:https://github.com/filipeneves/omc-android.git")
                        developerConnection.set("scm:git:ssh://git@github.com/filipeneves/omc-android.git")
                    }
                }
            }
        }
    }
}
