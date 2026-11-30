# Timebill browser with transactional CDI

Run the example from the repository root with JDK 25.

```sh
./gradlew :examples:timebill-cdi:runPayara
```

Open [the browser](http://localhost:8080/) to browse schema revisions, render stored objects with an optional binary header, add random workspaces, or explore indexes and keys on the overview page. To run alongside the [EJB example](../timebill-web/README.md), use `-PhttpPort=8081`. Each module has its own default store under `build/demo/timebill.mv`. Set `-PstoreFile=/absolute/path/to/demo.mv` to keep the store across clean builds.

[StoreStartup](src/main/kotlin/net/codesup/hardgraph/example/StoreStartup.kt) owns an application-scoped store opened through `ObjectStoreBootstrap.open()` with the shared Timebill registration DSL and the runtime-only MVStore provider. It produces the injectable `JtaSession` and closes the store at undeployment.

[SampleDataStartup](src/main/kotlin/net/codesup/hardgraph/example/SampleDataStartup.kt) observes CDI application initialization and seeds three workspaces when the index is empty. [TimebillResource](src/main/kotlin/net/codesup/hardgraph/example/TimebillResource.kt) is a request-scoped JAX-RS resource. Both use `@Transactional` with the default `REQUIRED` propagation. The injected session enlists on first use, and Payara completes the transaction.

To deploy separately, build the WAR with `./gradlew :examples:timebill-cdi:war` and set the JVM property `hardgraph.file` on the target Payara instance.

## Logging

Hardgraph logs at INFO by default. Add `-PhardgraphLogLevel=DEBUG` or `-PhardgraphLogLevel=TRACE` to the Gradle launch command to enable session and metadata logs or individual record operations. These settings change only the Hardgraph logger category.

For standalone launches, copy the [example JUL configuration](../timebill-common/logging.properties) and set `net.codesup.hardgraph.level` to `FINE` for DEBUG or `FINEST` for TRACE. Pass `--logProperties /path/to/logging.properties` when launching Payara Micro directly.

## Rollback integration test

Run `./gradlew :examples:timebill-cdi:test` to deploy a test WAR on Payara Micro with a temporary store. A test-only REST resource writes a workspace, checks that its revision and index entry are visible, and throws a runtime exception. A second HTTP request checks both in a new transaction. The regular WAR excludes the test resource.
