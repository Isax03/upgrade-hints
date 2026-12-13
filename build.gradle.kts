import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.3.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.upgradehints"
version = "0.4.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdea("2025.3.6")
        testFramework(TestFrameworkType.Platform)
    }
    // Maven's own version ordering (ComparableVersion). Only the JDK is needed at runtime.
    implementation("org.apache.maven:maven-artifact:3.9.11") {
        isTransitive = false
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

kotlin {
    jvmToolchain(21)
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "253"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            // The oldest supported release; add an installed IDE with -PverifyIde=<path>.
            create(IntelliJPlatformType.IntellijIdea, "2025.3.6")
            providers.gradleProperty("verifyIde").orNull?.let { local(file(it)) }
        }
    }
}
