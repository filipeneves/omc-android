import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `maven-publish`
}

description = "Open Manga Chapter (.omc) for Kotlin/JVM: read, validate, write and lay out chapters. No dependencies."

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
    withSourcesJar()
    withJavadocJar()
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

publishing {
    publications {
        create<MavenPublication>("release") {
            artifactId = "omc-core"
            from(components["java"])
            pom {
                name.set("omc-core")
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
