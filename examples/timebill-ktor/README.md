# Timebill browser with Ktor

From the repository root, run the example with JDK 25 and open [the browser](http://localhost:8080/).

```sh
./gradlew :examples:timebill-ktor:run
```

Use `-PhttpPort=8082` to change the port or `-PstoreFile=/absolute/path/to/timebill.mv` to keep data outside the module's `build/demo` directory. For standalone deployment, run `:examples:timebill-ktor:installDist` and launch `examples/timebill-ktor/build/install/timebill-ktor/bin/timebill-ktor`. The installed launcher accepts `-Dhttp.port` and `-Dhardgraph.file` through `JAVA_OPTS` and defaults to `timebill-demo.mv` in the working directory.

The Ktor CIO server shares the browser UI, Timebill model, schema publication, workspace index and SVG renderer with the [EJB](../timebill-web/README.md) and [CDI](../timebill-cdi/README.md) examples. It serves layout and object revisions, the optional binary header, store statistics, index keys and their matching revisions. It seeds three workspace graphs when the index is empty.

[LocalTimebillStore](src/main/kotlin/net/codesup/hardgraph/example/ktor/LocalTimebillStore.kt) opens the runtime-only MVStore provider through the shared bootstrap. Each workspace request uses a local Hardgraph session. A successful operation commits before Ktor sends the response. An exception escaping the scope rolls back the graph and its index entries before the session closes. The application closes the store on shutdown.

## Logging

Hardgraph logs at INFO by default. Add `-PhardgraphLogLevel=DEBUG` or `-PhardgraphLogLevel=TRACE` to the Gradle launch command to enable session and metadata logs or individual record operations. These settings change only the Hardgraph logger category.

For standalone launches, copy the [example JUL configuration](../timebill-common/logging.properties) and set `net.codesup.hardgraph.level` to `FINE` for DEBUG or `FINEST` for TRACE. Pass `-Djava.util.logging.config.file=/path/to/logging.properties` through `JAVA_OPTS` when launching the installed distribution.

## Measuring startup

Build the three deployables first, then supply the Payara Micro 7.2026.10 executable JAR used by the Gradle examples.

```sh
./gradlew :examples:timebill-web:war :examples:timebill-cdi:war :examples:timebill-ktor:installDist
python3 examples/compare-startup.py --payara-jar /path/to/payara-micro-7.2026.10.jar
```

The script launches one JVM at a time. It times from process creation through the first successful HTTP response from `GET /api/workspaces` containing three named workspaces with three tasks each. This includes model registration, schema publication, index creation, seeding, and the first indexed graph read. Each launch uses an empty store and each Payara launch uses a fresh deployment directory. The script rotates the launch order, polls at 50 ms intervals, and excludes Gradle builds and shutdown. OS file caches remain warm across runs.

On an Apple M2 Max running macOS and Amazon Corretto 25.0.5.1, six launches per application gave the following times in seconds.

| Application | Round 1 | Round 2 | Round 3 | Round 4 | Round 5 | Round 6 | Median |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Ktor CIO 3.6.2 | 1.030 | 1.033 | 1.219 | 1.083 | 1.085 | 1.508 | **1.084** |
| Payara Micro 7.2026.10 with CDI | 5.550 | 5.331 | 5.466 | 5.486 | 5.662 | 7.377 | **5.518** |
| Payara Micro 7.2026.10 with EJB | 5.915 | 6.096 | 7.168 | 5.566 | 5.644 | 7.570 | **6.006** |

Ktor reached readiness about 4.4 seconds earlier than CDI and 4.9 seconds earlier than EJB at the median. CDI had a lower median than EJB, but their ranges overlapped. These measurements cover the complete example deployments, including Payara WAR deployment and JTA setup.
