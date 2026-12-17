package dev.upgradehints

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.parse.GradleBuildParser
import dev.upgradehints.parse.PomParser
import dev.upgradehints.parse.TomlCatalogParser
import org.junit.Assert.assertEquals
import org.junit.Test

class ParsersTest {

    /** Each declaration as "coordinates=version", checking that the span points at the version text. */
    private fun summarize(text: String, declarations: List<Declaration>): List<String> = declarations.map { d ->
        assertEquals("span of ${d.label}", d.version, text.substring(d.versionSpan.start, d.versionSpan.end))
        d.coordinates.joinToString(",") + "=" + d.version
    }

    @Test
    fun `version catalog`() {
        val text = """
            [versions]
            kotlin = "2.0.0"   # comment
            ktor = { strictly = "2.3.0" }
            unused = "9.9.9"

            [libraries]
            guava = "com.google.guava:guava:32.0.0-jre"
            junit = { module = "junit:junit", version = "4.12" }
            stdlib = { group = "org.jetbrains.kotlin", name = "kotlin-stdlib", version.ref = "kotlin" }
            reflect = { module = "org.jetbrains.kotlin:kotlin-reflect", version = { ref = "kotlin" } }
            ktor-core = { module = "io.ktor:ktor-server-core", version.ref = "ktor" }
            managed = { module = "org.slf4j:slf4j-api" }
            dynamic = "a.b:c:1.+"
            'quoted' = { module = "x.y:z", version = "1.0" }

            [bundles]
            all = ["guava", "junit"]

            [plugins]
            kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
            detekt = "io.gitlab.arturbosch.detekt:1.23.0"
            spotless = { id = "com.diffplug.spotless", version = "6.25.0" }
        """.trimIndent()

        assertEquals(
            listOf(
                "org.jetbrains.kotlin:kotlin-stdlib,org.jetbrains.kotlin:kotlin-reflect,org.jetbrains.kotlin.jvm:org.jetbrains.kotlin.jvm.gradle.plugin=2.0.0",
                "io.ktor:ktor-server-core=2.3.0",
                "com.google.guava:guava=32.0.0-jre",
                "junit:junit=4.12",
                "x.y:z=1.0",
                "io.gitlab.arturbosch.detekt:io.gitlab.arturbosch.detekt.gradle.plugin=1.23.0",
                "com.diffplug.spotless:com.diffplug.spotless.gradle.plugin=6.25.0",
            ),
            summarize(text, TomlCatalogParser.parse(text)),
        )
    }

    @Test
    fun `shared catalog version is labelled by its name`() {
        val text = "[versions]\nk = \"1.0\"\n[libraries]\na = { module = \"g:a\", version.ref = \"k\" }\nb = { module = \"g:b\", version.ref = \"k\" }\n"
        val declaration = TomlCatalogParser.parse(text).single()
        assertEquals("'k'", declaration.label)
        assertEquals(listOf(Coordinate("g", "a"), Coordinate("g", "b")), declaration.coordinates)
    }

    @Test
    fun pom() {
        val text = """
            <project>
              <groupId>me</groupId>
              <artifactId>app</artifactId>
              <version>1.0.0-SNAPSHOT</version>
              <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>3.2.0</version>
              </parent>
              <properties>
                <jackson.version>2.15.0</jackson.version>
                <java.version>21</java.version>
              </properties>
              <dependencies>
                <dependency>
                  <groupId>com.fasterxml.jackson.core</groupId>
                  <artifactId>jackson-databind</artifactId>
                  <version>${'$'}{jackson.version}</version>
                  <exclusions>
                    <exclusion><groupId>x</groupId><artifactId>y</artifactId></exclusion>
                  </exclusions>
                </dependency>
                <dependency>
                  <artifactId>jackson-core</artifactId>
                  <groupId>com.fasterxml.jackson.core</groupId>
                  <version>${'$'}{jackson.version}</version>
                </dependency>
                <dependency>
                  <groupId>org.slf4j</groupId>
                  <artifactId>slf4j-api</artifactId>
                </dependency>
                <!--
                <dependency><groupId>old</groupId><artifactId>gone</artifactId><version>1.0</version></dependency>
                -->
                <dependency>
                  <groupId>self</groupId>
                  <artifactId>other</artifactId>
                  <version>${'$'}{project.version}</version>
                </dependency>
              </dependencies>
              <build>
                <plugins>
                  <plugin>
                    <artifactId>maven-compiler-plugin</artifactId>
                    <version>3.11.0</version>
                    <configuration><release>21</release></configuration>
                  </plugin>
                  <plugin>
                    <groupId>org.codehaus.mojo</groupId>
                    <artifactId>exec-maven-plugin</artifactId>
                    <dependencies>
                      <dependency>
                        <groupId>org.ow2.asm</groupId>
                        <artifactId>asm</artifactId>
                        <version>9.5</version>
                      </dependency>
                    </dependencies>
                  </plugin>
                </plugins>
              </build>
            </project>
        """.trimIndent()

        assertEquals(
            listOf(
                "org.springframework.boot:spring-boot-starter-parent=3.2.0",
                "com.fasterxml.jackson.core:jackson-databind,com.fasterxml.jackson.core:jackson-core=2.15.0",
                "org.apache.maven.plugins:maven-compiler-plugin=3.11.0",
                "org.ow2.asm:asm=9.5",
            ),
            summarize(text, PomParser.parse(text)),
        )
    }

    @Test
    fun `gradle kotlin and groovy scripts`() {
        val text = """
            plugins {
                id("org.springframework.boot") version "3.2.0"
                id 'com.github.ben-manes.versions' version '0.51.0'
                kotlin("jvm") version "2.0.0"
                id("no.version")
            }
            val ktor = "2.3.0"
            dependencies {
                implementation("com.squareup.okhttp3:okhttp:4.12.0")
                implementation 'org.apache.commons:commons-lang3:3.14.0'
                implementation("io.ktor:ktor-client:${'$'}ktor")
                implementation(group = "joda-time", name = "joda-time", version = "2.12.5")
                testImplementation("org.junit.jupiter:junit-jupiter:5.10.0:tests@jar")
                // implementation("commented:out:1.0")
                /* implementation("block:comment:1.0") */
                implementation(platform("org.springframework.boot:spring-boot-dependencies:3.2.0"))
            }
            repositories { maven("https://example.com/maven2") }
        """.trimIndent()

        assertEquals(
            listOf(
                "org.springframework.boot:org.springframework.boot.gradle.plugin=3.2.0",
                "com.github.ben-manes.versions:com.github.ben-manes.versions.gradle.plugin=0.51.0",
                "org.jetbrains.kotlin.jvm:org.jetbrains.kotlin.jvm.gradle.plugin=2.0.0",
                "com.squareup.okhttp3:okhttp=4.12.0",
                "org.apache.commons:commons-lang3=3.14.0",
                "joda-time:joda-time=2.12.5",
                "org.junit.jupiter:junit-jupiter=5.10.0",
                "org.springframework.boot:spring-boot-dependencies=3.2.0",
                "io.ktor:ktor-client=2.3.0",
            ).sorted(),
            summarize(text, GradleBuildParser.parse(text)).sorted(),
        )
    }

    @Test
    fun `shared versions remember where they are used`() {
        val d = "${'$'}"
        val text = "val v = \"1.0\"\nimplementation(\"g:a:${d}v\")\nimplementation(group = \"g\", name = \"b\", version = v)\n"
        val declaration = GradleBuildParser.parse(text).single()
        assertEquals("v", declaration.sharedName)
        assertEquals(
            listOf("g:a" to "v", "g:b" to "v"),
            declaration.usages.map { it.coordinate.toString() to text.substring(it.span.start, it.span.end) },
        )
        assertEquals(listOf(1, 2), declaration.usages.map { u -> text.substring(0, u.span.start).count { it == '\n' } })
    }

    @Test
    fun `gradle variable defined twice goes to the nearest definition above`() {
        val d = "${'$'}"
        val text = """
            implementation("g:early:${d}v")
            subprojects {
                val v = "1.0"
                implementation("g:a:${d}v")
            }
            allprojects {
                val v = "2.0"
                implementation("g:b:${d}v")
            }
        """.trimIndent()
        assertEquals(
            listOf("g:early,g:a=1.0", "g:b=2.0"),
            summarize(text, GradleBuildParser.parse(text)),
        )
    }

    @Test
    fun `gradle versions held in variables`() {
        val d = "${'$'}"
        val text = """
            val libVersion = "2.3.0"
            const val shared: String = "1.5.0"
            val viaExtra by extra("3.0.0")
            extra["bracket"] = "4.0.0"
            def groovyDef = '5.0.0'
            ext.groovyExt = '6.0.0'
            ext {
                inBlock = '7.0.0'
                set("setInBlock", "8.0.0")
            }
            val unused = "9.9.9"
            val dynamic = "1.+"
            val notInterpolated = "1.0.0"
            dependencies {
                implementation("com.package:lib:${d}{libVersion}")
                implementation("com.package:a:${d}shared")
                implementation("com.package:b:${d}{shared}")
                implementation("com.package:c:${d}{rootProject.extra["viaExtra"]}")
                implementation("com.package:d:${d}bracket")
                implementation "com.package:e:${d}groovyDef"
                implementation "com.package:f:${d}{rootProject.ext.groovyExt}"
                implementation(group = "com.package", name = "g", version = inBlock)
                implementation(group: 'com.package', name: 'h', version: "${d}setInBlock")
                implementation("com.package:i:${d}dynamic")
                implementation 'com.package:j:${d}notInterpolated'
            }
        """.trimIndent()

        assertEquals(
            listOf(
                "com.package:lib=2.3.0",
                "com.package:a,com.package:b=1.5.0",
                "com.package:c=3.0.0",
                "com.package:d=4.0.0",
                "com.package:e=5.0.0",
                "com.package:f=6.0.0",
                "com.package:g=7.0.0",
                "com.package:h=8.0.0",
            ),
            summarize(text, GradleBuildParser.parse(text)),
        )
    }
}
