# Dependency Upgrade Hints

An IntelliJ Platform plugin that shows the newest available version next to each dependency, colored by
kind of upgrade, and upgrades it with Alt+Enter.

Colors: **blue** major, **yellow** minor, **green** patch, **magenta** prerelease.

**Gradle**

![Hints in a Gradle build script](docs/screenshots/gradle.png)

**Maven**

![Hints in a pom.xml](docs/screenshots/maven.png)

**npm**

![Hints in a package.json](docs/screenshots/npm.png)

## Supported files

| File | What is read |
|---|---|
| `pom.xml` | `<dependency>`, `<plugin>`, `<extension>`, `<parent>`, versions inline or through `${property}` |
| `*.versions.toml` | `[versions]`, `[libraries]`, `[plugins]`, including `version.ref` and rich versions |
| `build.gradle`, `build.gradle.kts` | literal `"group:artifact:version"`, named arguments, `id("…") version "…"`, `kotlin("…") version "…"`, versions in a variable of the same file (`val v = "…"`, `def v = '…'`, `by extra("…")`, `ext.v`, `ext { v = … }`) used as `"g:a:$v"`, `"g:a:${v}"` or `version = v` |
| `package.json` | `dependencies`, `devDependencies`, `optionalDependencies` with an exact version, optionally after `^`, `~`, `=`, `>=` |

Versions computed in code or read from other files (such as `gradle.properties`), ranges, dynamic versions (`1.+`, `latest`), `workspace:` and `catalog:` references are left alone.
A version shared by several artifacts (`version.ref`, `${property}`, a Gradle variable) is upgraded where it is defined,
and only versions that every artifact using it publishes are proposed. When some artifacts lack a newer version, the hint
says which ones hold it back (`→ 3.5.0 · 3.5.1 held back by spring-boot-starter-actuator`). Each artifact's own line
shows its newest version, marked `shared version 'name'`, and Alt+Enter there upgrades the shared version.

## Features

- **Hints** at the end of the line, with a colored mark on the scrollbar.
- **Alt+Enter** on a dependency: upgrade to the newest major, minor, patch or prerelease, or open its page
  (Maven Central, Gradle Plugin Portal, npmjs.com).
- **Upgrade All Dependencies…** in the editor's context menu and in *Tools*: latest, no majors, or patches only.
- **Inspection** *Newer dependency version available* (weak warning): every upgrade is an IDE problem, so it shows
  in the Problems view, *Code → Inspect Code*, Qodana, and in AI agents that read problems through the IDE's MCP server.
- **Show Dependency Upgrade Hints** in *Tools* to turn the hints on and off.
- **English and Italian.** The language follows the IDE, or the operating system when the IDE is in English
  (IntelliJ has no Italian language pack); it can be chosen in *Settings → Tools → Dependency Upgrade Hints*.

## Repositories and credentials

Versions are looked up in the repositories your build already uses, so private repositories (Nexus, Artifactory,
Reposilite, GitHub Packages, Verdaccio…) work without extra setup.

**Gradle** — `settings.gradle(.kts)`, the root build script and the file itself:
`mavenCentral()`, `google()`, `gradlePluginPortal()`, `mavenLocal()`, `maven("url")` and `maven { url = … }`.
Repositories in `pluginManagement` are used for plugins, the others for libraries. Credentials can be literals,
Gradle properties (`providers.gradleProperty("x")`, `findProperty("x")`, a Groovy property), environment variables
(`System.getenv("X")`), or `credentials(PasswordCredentials::class)` with `<name>Username` / `<name>Password`.
Properties come from `gradle.properties` in the build and in the Gradle user home, and from `ORG_GRADLE_PROJECT_*`.
A build that declares no repositories uses the fallback list in *Settings → Tools → Dependency Upgrade Hints*.

**Maven** — `<repositories>` and `<pluginRepositories>` in the pom, the active profiles of `~/.m2/settings.xml`,
and Maven Central. The settings' `<mirrors>` are applied and `<servers>` credentials attached by repository id.
Passwords encrypted with `settings-security.xml` are not supported.

**npm, pnpm, Yarn** — `.npmrc` in the home folder and in every folder up to the package (`registry`,
`@scope:registry`, `//host/path/:_authToken`, `:_auth`, `:username` + `:_password`), and `.yarnrc.yml`
(`npmRegistryServer`, `npmAuthToken`, `npmScopes`). `${VAR}` placeholders are filled from the environment.

Credentials are sent only to the repository they belong to, and are never logged.

## Building

Requires JDK 21.

```shell
./gradlew test          # unit and IDE tests
./gradlew buildPlugin   # build/distributions/upgrade-hints-<version>.zip
./gradlew runIde        # a sandbox IDE with the plugin installed
```

Install the zip with *Settings → Plugins → ⚙ → Install Plugin from Disk…*.

`./gradlew verifyPlugin` checks compatibility with IntelliJ IDEA 2025.3; add an installed IDE with
`-PverifyIde="<path to the IDE>"`.

## Credits

Inspired by the VS Code extension
[Package Json Upgrade](https://marketplace.visualstudio.com/items?itemName=codeandstuff.package-json-upgrade)
by Per Sandström ([source](https://github.com/pgsandstrom/package-json-upgrade), MIT). This plugin is a separate
implementation for the IntelliJ Platform; the hint colors follow the original's.

## License

[MIT](LICENSE) © 2026 Isax03

The plugin bundles [Apache Maven Artifact](https://maven.apache.org/ref/3.9.11/maven-artifact/) for Maven's
version ordering, under the Apache License 2.0; see [NOTICE](NOTICE).
