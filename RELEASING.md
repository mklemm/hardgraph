# Releasing Hardgraph to Maven Central and GitHub

Gradle stages seven publications under `net.codesup.hardgraph`. The six libraries are `hardgraph-core`, `hardgraph-mvstore-api`, `hardgraph-mvstore`, `hardgraph-jta`, `hardgraph-maintenance`, and `hardgraph-web`. Each includes a POM, binary JAR, sources JAR, and Dokka HTML documentation in a Javadoc-classified JAR. The seventh publication, `hardgraph-mvstore-se-bom`, is a Maven platform for local Java SE applications.

## Published artifact names

Edit the **values** in the `artifactIds` map in the [root build](build.gradle.kts). For example, `"core" to "hardgraph-core"` publishes `net.codesup.hardgraph:hardgraph-core`. The local project path stays `:core`. Gradle uses the published coordinates for inter-module dependencies and BOM constraints.

For a one-off override, pass `-PartifactId.core=custom-core` when staging. Use a clean staging directory when changing names for an existing version.

## Stage, verify, and release

Run from the repository root with JDK 25. Choose an unused release version and use the same value throughout. The project version is set by `releaseVersion` in `gradle.properties`.

```sh
release_version=0.5.0
./gradlew clean
./gradlew -PreleaseVersion="$release_version" build publishAllPublicationsToStagingRepository
./gradlew --no-configuration-cache -PreleaseVersion="$release_version" jreleaserDeploy --dryrun
```

Gradle stages the Maven repository under `build/staging-deploy/<version>/`. JReleaser 1.20.0 validates the POMs and signs the staged artifacts. The dry run prepares the Central Portal bundle locally. To publish only to Maven Central, run:

```sh
./gradlew --no-configuration-cache -PreleaseVersion="$release_version" jreleaserDeploy
```

The release uses the same developer identity as easy-getopts (`mklemm`, Mirko Klemm, `mklemm@codesup.net`) and its existing Central Portal and GPG setup. JReleaser reads `JRELEASER_MAVENCENTRAL_USERNAME`, `JRELEASER_MAVENCENTRAL_PASSWORD`, and `JRELEASER_GPG_PASSPHRASE` from the environment or `~/.jreleaser/config.toml`. File-mode signing uses `~/.gnupg/public.pgp` and `~/.gnupg/private.pgp`. The publishing account needs access to the group namespace. The Maven-only workflow uses the generic releaser and requires no GitHub token.

## Publish to Maven Central and GitHub together

Commit the release version, build configuration, documentation and sources before staging. Run from the release commit so the GitHub tag matches the artifacts. Set `JRELEASER_GITHUB_TOKEN` in your release environment or JReleaser user configuration. The token needs **Contents: write** permission on `mklemm/hardgraph`.

After the clean build and staging steps above, use the following commands **in place of the Maven-only deployment**:

```sh
./gradlew --no-configuration-cache -PgithubRelease=true jreleaserFullRelease --dryrun
./gradlew --no-configuration-cache -PgithubRelease=true jreleaserFullRelease
```

The full workflow deploys the staged artifacts to Central, then creates the `v<version>` tag and a GitHub release titled `Hardgraph <version>` with generated release notes. If Central publication succeeded but the GitHub step is still pending, run `./gradlew --no-configuration-cache -PgithubRelease=true jreleaserRelease` from the same release commit to complete just the GitHub step.

## Using the SE BOM

A Maven application can declare one ordinary POM dependency to pull in the API and typed options at compile time and the MVStore provider at runtime. Replace `VERSION` with the published release.

```xml
<dependency>
    <groupId>net.codesup.hardgraph</groupId>
    <artifactId>hardgraph-mvstore-se-bom</artifactId>
    <version>VERSION</version>
    <type>pom</type>
</dependency>
```

Applications that only want version management can import the same POM under `dependencyManagement` with `<scope>import</scope>` and declare the desired dependencies explicitly. The JTA adapter is published separately.
