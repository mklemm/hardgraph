# Timebill schema browser

Run from the Hardgraph repository root with JDK 25:

```sh
./gradlew :examples:timebill-web:runPayara
```

Open [the schema browser](http://localhost:8080/). Filter by a class name such as `Timesheet`, select an exact revision, and scroll across its SVG. The list comes from the published schema, including layouts with no stored objects. Under **Stored object revisions**, select an object by class, history ID and revision ID to inspect its actual payload. Select **Include binary record header** to show the header and payload together on the same byte-offset ruler. The workspace list shows seeded Timebill graphs. **Add random workspace** writes another graph through a container-managed JTA transaction.

Open **Store overview** to see committed counts across the whole store. It counts pins per object revision, distinguishes ClassLayout histories from published revisions, and counts a shared lookup key once per active index. Select an index name, choose a key, and follow a history and revision ID to open its stored SVG. Keys show their exact hexadecimal bytes and a text preview when they contain printable UTF-8.

Use `-PhttpPort=8081` for a different port and `-PstoreFile=/absolute/path/to/demo.mv` for a persistent file outside the build directory. The default file is `examples/timebill-web/build/demo/timebill.mv`. Gradle clean removes that default file. For deployment to an existing Payara Micro instance, build the WAR with `./gradlew :examples:timebill-web:war` and set the JVM property `hardgraph.file` to the desired database path.

## Logging

Hardgraph logs at INFO by default. Add `-PhardgraphLogLevel=DEBUG` or `-PhardgraphLogLevel=TRACE` to the Gradle launch command to enable session and metadata logs or individual record operations. These settings change only the Hardgraph logger category.

For standalone launches, copy the [example JUL configuration](../timebill-common/logging.properties) and set `net.codesup.hardgraph.level` to `FINE` for DEBUG or `FINEST` for TRACE. Pass `--logProperties /path/to/logging.properties` when launching Payara Micro directly.

## Startup and transaction ownership

- [StoreStartup](src/main/kotlin/net/codesup/hardgraph/example/StoreStartup.kt) is an eager singleton EJB. It calls `ObjectStoreBootstrap.open(path)` to discover the runtime-only MVStore provider, applies the shared `registerTimebillModel()` DSL, publishes the schema, and prepares the workspace index. It binds Hardgraph to Payara's transaction manager and synchronization registry and closes the store at undeployment.
- [SessionProducer](src/main/kotlin/net/codesup/hardgraph/example/SessionProducer.kt) supplies a CDI-injectable `JtaSession`. [SampleDataStartup](src/main/kotlin/net/codesup/hardgraph/example/SampleDataStartup.kt) explicitly depends on the store singleton and seeds three workspaces, their sellers, and randomized tasks when the workspace index is empty.
- [TimebillResource](src/main/kotlin/net/codesup/hardgraph/example/TimebillResource.kt) is a JAX-RS resource declared `@Stateless`, `@LocalBean`, and `@TransactionAttribute(REQUIRED)`. Its injected session joins the calling transaction. Payara owns commit and rollback. Hardgraph is the single enlisted storage resource and uses one-phase commit.
- `GET /api/objects` lists stored Timebill revisions. `GET /api/objects/{history}/{revision}?includeHeader=true` renders one exact record. Omitting the query parameter shows the payload alone.
- `GET /api/layouts` lists published class names, history IDs, and revision IDs. `GET /api/layouts/{history}/{revision}` renders that exact layout with the maintenance diagram generator. `GET /api/workspaces` and `POST /api/workspaces` demonstrate transactional reads and writes.

The WAR compiles the immutable model and registry DSL directly from the Timebill fixture sources. Payara supplies Jakarta EE. The WAR supplies Hardgraph and its H2 version, selected by the application-first classloader in [glassfish-web.xml](../timebill-common/src/main/webapp/WEB-INF/glassfish-web.xml).
