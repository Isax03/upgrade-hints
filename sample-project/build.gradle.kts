plugins {
    kotlin("jvm") version "2.4.21"                                  // minor
    kotlin("plugin.spring") version "2.4.21"                        // minor
    id("org.springframework.boot") version "4.1.3"                  // minor
    id("io.spring.dependency-management") version "1.1.6"           // patch
    alias(libs.plugins.spotless)
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web:4.1.3")   // minor
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.0")       // patch
    implementation("com.squareup.okhttp3:okhttp:4.12.0")                       // major
    implementation("org.apache.commons:commons-lang3:3.22.0")                  // up to date
    implementation(libs.guava)
    implementation(libs.bundles.ktor)
    runtimeOnly("org.postgresql:postgresql:42.7.12")                           // patch
    compileOnly(group = "org.projectlombok", name = "lombok", version = "1.18.42") // patch

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")               // major
    testImplementation("org.assertj:assertj-core:3.27.3")                      // patch
    testImplementation("org.slf4j:slf4j-api:2.1.0-alpha0")                     // prerelease
    testImplementation(libs.testcontainers)
}
