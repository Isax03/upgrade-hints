package dev.upgradehints

import dev.upgradehints.model.Coordinate
import dev.upgradehints.repo.Auth
import dev.upgradehints.repo.Repository
import dev.upgradehints.repo.sources.Env
import dev.upgradehints.repo.sources.RepositoryResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Path

class RepositoriesTest {
    private val home: Path = Path.of("/home/me").toAbsolutePath()
    private val project: Path = Path.of("/work/app").toAbsolutePath()

    private fun env(files: Map<Path, String>, vars: Map<String, String> = emptyMap()) =
        Env(home, vars) { files[it] }

    private val library = Coordinate("org.example", "lib")
    private val plugin = Coordinate.gradlePlugin("org.example.plugin")
    private val defaults = listOf("https://fallback.example.com/maven2")

    // --- Gradle -----------------------------------------------------------------------------------

    private val settingsKts = """
        pluginManagement {
            repositories {
                gradlePluginPortal()
                maven("https://plugins.corp.example.com/releases")
            }
        }
        dependencyResolutionManagement {
            repositories {
                mavenCentral()
                google()
                mavenLocal()
                // maven("https://commented.example.com")
                maven {
                    name = "corp"
                    url = uri("https://repo.corp.example.com/releases/")
                    credentials {
                        username = providers.gradleProperty("corpUser").get()
                        password = System.getenv("CORP_PASSWORD")
                    }
                }
                maven {
                    name = "reposilite"
                    url = uri("${'$'}{reposiliteUrl}/private")
                    credentials(PasswordCredentials::class)
                }
            }
        }
    """.trimIndent()

    @Test
    fun `gradle settings repositories with credentials`() {
        val files = mapOf(
            project.resolve("settings.gradle.kts") to settingsKts,
            project.resolve("gradle.properties") to "corpUser=alice\nreposiliteUrl=https://reposilite.corp.example.com\n",
            home.resolve(".gradle/gradle.properties") to "reposiliteUsername=bob\nreposilitePassword=s3cret\n",
        )
        val context = RepositoryResolver.compute(
            project.resolve("gradle/libs.versions.toml"), "libs.versions.toml", "", defaults,
            env(files, mapOf("CORP_PASSWORD" to "pw")),
        )

        assertEquals(
            listOf(
                Repository.Maven(Repository.MAVEN_CENTRAL),
                Repository.Maven(Repository.GOOGLE),
                Repository.Maven(home.resolve(".m2/repository").toUri().toString().trimEnd('/')),
                Repository.Maven("https://repo.corp.example.com/releases", Auth.Basic("alice", "pw")),
                Repository.Maven("https://reposilite.corp.example.com/private", Auth.Basic("bob", "s3cret")),
            ),
            context.repositoriesFor(library),
        )
        assertEquals(
            listOf(Repository.Maven(Repository.GRADLE_PLUGIN_PORTAL), Repository.Maven("https://plugins.corp.example.com/releases")),
            context.repositoriesFor(plugin),
        )
    }

    @Test
    fun `groovy build script repositories`() {
        val build = """
            repositories {
                mavenCentral()
                maven {
                    url 'https://nexus.example.com/repository/maven-public/'
                    credentials {
                        username nexusUser
                        password nexusPassword
                    }
                }
                maven { url = "https://plain.example.com/m2" }
            }
        """.trimIndent()
        val files = mapOf(home.resolve(".gradle/gradle.properties") to "nexusUser=u\nnexusPassword=p")
        val context = RepositoryResolver.compute(project.resolve("build.gradle"), "build.gradle", build, defaults, env(files))
        assertEquals(
            listOf(
                Repository.Maven(Repository.MAVEN_CENTRAL),
                Repository.Maven("https://nexus.example.com/repository/maven-public", Auth.Basic("u", "p")),
                Repository.Maven("https://plain.example.com/m2"),
            ),
            context.repositoriesFor(library),
        )
        // No pluginManagement: plugins come from the Plugin Portal, as in Gradle.
        assertEquals(listOf(Repository.Maven(Repository.GRADLE_PLUGIN_PORTAL)), context.repositoriesFor(plugin))
    }

    @Test
    fun `gradle without repositories uses the fallback`() {
        val context = RepositoryResolver.compute(project.resolve("build.gradle.kts"), "build.gradle.kts", "dependencies { }", defaults, env(emptyMap()))
        assertEquals(listOf(Repository.Maven("https://fallback.example.com/maven2")), context.repositoriesFor(library))
    }

    // --- Maven ------------------------------------------------------------------------------------

    @Test
    fun `maven pom repositories with settings mirrors servers and profiles`() {
        val pom = """
            <project>
              <properties><repo.base>https://repo.corp.example.com</repo.base></properties>
              <repositories>
                <repository><id>corp</id><url>${'$'}{repo.base}/releases</url></repository>
                <repository><id>mirrored</id><url>https://old.example.com/m2</url></repository>
              </repositories>
              <pluginRepositories>
                <pluginRepository><id>corp-plugins</id><url>https://repo.corp.example.com/plugins/</url></pluginRepository>
              </pluginRepositories>
              <distributionManagement>
                <repository><id>deploy</id><url>https://deploy.example.com</url></repository>
              </distributionManagement>
              <!-- <repositories><repository><id>x</id><url>https://commented.example.com</url></repository></repositories> -->
            </project>
        """.trimIndent()
        val settings = """
            <settings>
              <servers>
                <server><id>corp</id><username>alice</username><password>${'$'}{env.CORP_PW}</password></server>
                <server><id>enc</id><username>x</username><password>{COQLCE6DU6GtcS5P=}</password></server>
                <server><id>reposilite</id><username>bob</username><password>pw</password></server>
              </servers>
              <mirrors>
                <mirror><id>reposilite</id><url>https://reposilite.example.com/releases</url><mirrorOf>mirrored,central</mirrorOf></mirror>
              </mirrors>
              <profiles>
                <profile>
                  <id>extra</id>
                  <repositories><repository><id>extra</id><url>https://extra.example.com/m2</url></repository></repositories>
                </profile>
                <profile>
                  <id>off</id>
                  <repositories><repository><id>off</id><url>https://off.example.com/m2</url></repository></repositories>
                </profile>
              </profiles>
              <activeProfiles><activeProfile>extra</activeProfile></activeProfiles>
            </settings>
        """.trimIndent()
        val files = mapOf(home.resolve(".m2/settings.xml") to settings)
        val context = RepositoryResolver.compute(project.resolve("pom.xml"), "pom.xml", pom, defaults, env(files, mapOf("CORP_PW" to "pw1")))

        assertEquals(
            listOf(
                Repository.Maven("https://repo.corp.example.com/releases", Auth.Basic("alice", "pw1")),
                Repository.Maven("https://reposilite.example.com/releases", Auth.Basic("bob", "pw")),
                Repository.Maven("https://repo.corp.example.com/plugins"),
                Repository.Maven("https://extra.example.com/m2"),
            ),
            context.repositoriesFor(library),
        )
    }

    @Test
    fun `maven without settings uses central`() {
        val context = RepositoryResolver.compute(project.resolve("pom.xml"), "pom.xml", "<project/>", defaults, env(emptyMap()))
        assertEquals(listOf(Repository.Maven(Repository.MAVEN_CENTRAL)), context.repositoriesFor(library))
    }

    // --- npm --------------------------------------------------------------------------------------

    @Test
    fun `npmrc registries scopes and auth`() {
        val files = mapOf(
            home.resolve(".npmrc") to """
                //npm.corp.example.com/repository/npm/:_authToken=${'$'}{NPM_TOKEN}
                //registry.npmjs.org/:_authToken=public-token
            """.trimIndent(),
            project.resolve(".npmrc") to """
                ; project config
                registry=https://npm.corp.example.com/repository/npm/
                @acme:registry=https://acme.example.com/npm
                //acme.example.com/npm/:username=carol
                //acme.example.com/npm/:_password=${java.util.Base64.getEncoder().encodeToString("hunter2".toByteArray())}
            """.trimIndent(),
        )
        val context = RepositoryResolver.compute(project.resolve("package.json"), "package.json", "{}", defaults, env(files, mapOf("NPM_TOKEN" to "t0k")))

        assertEquals(
            listOf(Repository.Npm("https://npm.corp.example.com/repository/npm", Auth.Bearer("t0k"))),
            context.repositoriesFor(Coordinate.npm("react")),
        )
        assertEquals(
            listOf(Repository.Npm("https://acme.example.com/npm", Auth.Basic("carol", "hunter2"))),
            context.repositoriesFor(Coordinate.npm("@acme/ui")),
        )
    }

    @Test
    fun `npm defaults to the public registry without credentials`() {
        val context = RepositoryResolver.compute(project.resolve("package.json"), "package.json", "{}", defaults, env(emptyMap()))
        assertEquals(listOf(Repository.Npm(Repository.NPM_REGISTRY)), context.repositoriesFor(Coordinate.npm("react")))
    }

    @Test
    fun `yarnrc registries`() {
        val files = mapOf(
            project.resolve(".yarnrc.yml") to """
                nodeLinker: node-modules
                npmRegistryServer: "https://yarn.corp.example.com"
                npmAuthToken: "${'$'}{YARN_TOKEN}"
                npmScopes:
                  acme:
                    npmRegistryServer: "https://acme.example.com/npm"
                    npmAuthToken: scoped
            """.trimIndent(),
        )
        val context = RepositoryResolver.compute(project.resolve("package.json"), "package.json", "{}", defaults, env(files, mapOf("YARN_TOKEN" to "y")))
        assertEquals(listOf(Repository.Npm("https://yarn.corp.example.com", Auth.Bearer("y"))), context.repositoriesFor(Coordinate.npm("react")))
        assertEquals(listOf(Repository.Npm("https://acme.example.com/npm", Auth.Bearer("scoped"))), context.repositoriesFor(Coordinate.npm("@acme/ui")))
    }

    @Test
    fun `secrets never show in toString`() {
        assertFalse(Auth.Basic("u", "secret").toString().contains("secret"))
        assertFalse(Auth.Bearer("secret").toString().contains("secret"))
        assertFalse(Repository.Maven("https://x", Auth.Basic("u", "secret")).toString().contains("secret"))
    }
}
