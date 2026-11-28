# Publishing Hardgraph to Maven Central

Gradle stages five publications under `net.codesup.hardgraph`. The four libraries are `hardgraph-core`, `hardgraph-mvstore-api`, `hardgraph-mvstore`, and `hardgraph-jta`. Each includes a POM, binary JAR, sources JAR, and Dokka HTML documentation in a Javadoc-classified JAR. The fifth publication, `hardgraph-mvstore-se-bom`, is a Maven platform for local Java SE applications.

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

Gradle stages the Maven repository under `build/staging-deploy/<version>/`. JReleaser 1.20.0 validates the POMs and signs the staged artifacts. The dry run prepares the Central Portal bundle locally. To publish the verified release, run:

```sh
./gradlew --no-configuration-cache -PreleaseVersion="$release_version" jreleaserDeploy
```

The release uses the same developer identity as easy-getopts (`mklemm`, Mirko Klemm, `mklemm@codesup.net`) and its existing Central Portal and GPG setup. JReleaser reads `JRELEASER_MAVENCENTRAL_USERNAME`, `JRELEASER_MAVENCENTRAL_PASSWORD`, and `JRELEASER_GPG_PASSPHRASE` from the environment or `~/.jreleaser/config.toml`. File-mode signing uses `~/.gnupg/public.pgp` and `~/.gnupg/private.pgp`. The publishing account needs access to the group namespace. The workflow skips Git tags and hosted Git releases.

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
