# Timebill persistence comparison

The fixture imports a file-backed H2 snapshot through EclipseLink, writes a new Hardgraph store, then reopens it and compares every migrated record with its JPA-derived value. The migration checks data fidelity. A separate benchmark measures persistence and lookup times on synthetic graphs.

| Source | Contents |
| --- | --- |
| [Original Timebill entities](src/testFixtures/original/com/kscs/timebill/persistence/entities/) | Verbatim source, including application methods and DTO conversions. |
| [Standalone JPA entities](src/testFixtures/kotlin/com/kscs/timebill/persistence/entities/) | The mapped fields, constructors for JPA instantiation and initialization defaults used by the executable fixture. |
| [JPA configuration](src/testFixtures/resources/META-INF/) | Original ORM mapping and container persistence unit, plus a resource-local unit for the fixture. |
| [Hardgraph model](src/testFixtures/kotlin/net/codesup/hardgraph/timebill/model/) | Immutable records for all 13 entity types and inline values for the three embeddables. |
| [Model registration](src/testFixtures/kotlin/net/codesup/hardgraph/timebill/TimebillStore.kt) | Builder DSL, identity managers, and value codecs. |
| [Graph conversion](src/testFixtures/kotlin/net/codesup/hardgraph/timebill/TimebillGraph.kt) | Field-by-field conversion, including the day lists, baseline days and certificate email collection. |

## Run

From the repository root, run the synthetic comparison with `./gradlew :timebill-fixture:test`. It creates its own H2 database, including a workspace and its composed seller profile sharing a primary key. A separate test opens fresh JPA and Hardgraph sessions and walks every workspace property in the JPA metamodel, recursively comparing embeddables and associated entities. When both local database files are present, the suite also runs this comparison against the development snapshot.

To migrate a development snapshot, supply the H2 file and an unused destination. Relative paths resolve inside this fixture module. The development comparison test and the stored-revision diagram task read the destination shown below.

```sh
./gradlew :timebill-fixture:migrate --args='local/tables.mv.db local/timebill.mv'
```

The local H2 fixture was rebuilt from the development snapshot with randomized same-length text and binary values and consistently remapped UUIDs. Fixed role and mail-state labels, nulls, empty values, numbers and timestamps are preserved. The companion Hardgraph store is generated from this sanitized H2 file. Both belong in the Git-ignored `timebill-fixture/local/` directory. The migration opens H2 read-only with schema generation disabled. Set `TIMEBILL_DB_USER` and `TIMEBILL_DB_PASSWORD` for a snapshot with credentials other than the development defaults. Verification completes before the output file is published.

## Identity and associations

A JPA identity consists of an entity type and its primary key. The importer derives a stable Hardgraph history UUID from both, and allocates one UUIDv7 revision per history for each fresh import. Entities retain the relational UUID in `sourceId`. A role retains its string primary key in `name`. This allows a workspace and its composed seller, for example, to share a source key while retaining independent revision histories.

The immutable graph exposes children and shared targets as typed object references. Back-links that would introduce constructor cycles carry the parent's exact `VersionId` and can be followed through a session. JPA basic UUID columns keep their original values. Every entity row is stored as a top-level revision, including unreferenced rows. Embeddables, element collections, and their value elements are inline. The task referenced by an embedded day remains a shared entity. Binary fields use an immutable value with byte-wise equality. The fixture reads one source persistence context into memory and imports it in one object transaction.

## Performance benchmark

Run `./gradlew :timebill-fixture:benchmark` for the backend, page-size and schema-publication comparisons. The task creates fresh file-backed stores in a temporary directory and emits one `TIMEBILL` timing line per measurement. It runs separately from the regular test suite.

- **Inserts.** Each workspace graph contains six entities (workspace, seller, customer, project, task and timesheet), an embedded address and four embedded days. The days and project refer to the same task. Both backends index the timesheet month before insertion and commit batches of 100 workspace roots. Insertion time includes opening each persistence context, writing the graph and committing. It excludes schema creation, graph construction and conversion. H2 runs with `WRITE_DELAY=0`.
- **Month lookup.** The 10,000-graph case has exactly 10,000 timesheets across 60 months. Each lookup returns matching native primary IDs (166 or 167 per month). EclipseLink projects IDs using predicates on the indexed year and month columns. The benchmark checks the H2 execution plan for the composite index. Hardgraph queries its named equality index with a canonical `yyyy-MM` key.
- **Primary lookup.** Both backends load the same 512 distinct timesheets in a seeded random order, using a JPA UUID or an exact Hardgraph revision ID. Each read consumes the timesheet number and totals its four day entries. Provider fetch behavior and storage representation are part of this measurement.

Both query workloads run one warm-up pass and three measured passes. Each pass opens a fresh session or entity manager. The benchmark checks complete month memberships and primary-read results outside the timer. Reported microseconds per operation are elapsed-time averages for one process with warm backend and OS caches. Repeat the task in independent runs to assess variability.

### MVStore page-split comparison

Run `./gradlew :timebill-fixture:benchmark --tests '*.TimebillBenchmark.pageSplitTargets'`. It first exercises each target with 10,000 graphs, then builds four fresh 100,000-graph stores in 16, 4, 4, 16 KiB order. Every 100-graph transaction commits synchronously with the month index active. Each store contains six object records per graph.

The benchmark records the MVStore file length immediately after the writer closes. Each of the following workloads runs five times per store, with a separate reopen for each pass at the same page target. Timing excludes opening the store, binding the model, and result verification.

- Look up all 60 months in seeded random order and verify every revision ID.
- Read 512 seeded random primary IDs, materialize their timesheets and sum the embedded day minutes.
- Scan the object partition once with `loadAllByLayout`, materialize matching stored records, and verify the complete sorted list of timesheet IDs.

Reopening resets the MVStore cache. The operating system's filesystem cache remains available. File size includes metadata, postings and reusable space at close. [Measured page-size results](INSERT-PROFILE.md#page-split-comparison)

### Schema publication before inserts

Run `./gradlew :timebill-fixture:benchmark --tests '*.TimebillBenchmark.schemaPublicationTiming'`. Both paths bind the same model, open a fresh 16 KiB store, and create the timesheet month index. The prepublished path calls `publishSchema()` just before index creation. On the on-demand path, creating the index publishes its required layouts, and subsequent commits publish any further layouts used by the graphs.

After a 5,000-graph warm-up per mode, the benchmark runs four pairs of 100,000-graph trials. Each mode runs first in two pairs. Setup includes store open, model binding, optional schema publication and index creation. The first batch and remaining 999 batches time the write and synchronous commit of 100 prepared graphs each. The wall timer also includes graph construction and conversion. Verification of all 60 month buckets and store close follow timing. [Measured schema-publication results](INSERT-PROFILE.md#prepublication-versus-on-demand)

### Explicit versus automatic publication mode

Run `./gradlew :timebill-fixture:benchmark --tests '*.TimebillBenchmark.explicitPublicationModeTiming'`. Both modes include the bootstrap-provided `ArrayList` as a model root, publish the complete model, and create the month index before inserting. The four alternating pairs use the same fresh-store, warm-up, batch, timing and verification rules as the prepublication comparison. [Measured publication-mode results](INSERT-PROFILE.md#explicit-versus-automatic-publication-mode)

### Matched commit force policies

Run `./gradlew :timebill-fixture:benchmark --tests '*.TimebillBenchmark.matchedCommitForcePolicies'`. Both backends use fresh files, a 16 KiB page target and a month index. Each commits 100 graphs at a time. The forced H2 run executes `CHECKPOINT SYNC` after each JPA transaction and includes that command in insert time. The unforced H2 run uses ordinary commits with `WRITE_DELAY=0`. Each measured run checks the JFR file-force count for its database file during insertion. [Matched 100,000-graph results](INSERT-PROFILE.md#matched-commit-force-policies)

### Concurrent inserts and queries

Run `./gradlew :timebill-fixture:benchmark --tests '*.TimebillBenchmark.concurrentWorkloads'`. One- and ten-worker cases use fresh shared databases, Hardgraph’s chunk-buffer adapter with commit forcing disabled, and ordinary JPA/H2 commits. Workers divide the total graph count evenly into disjoint batches of 100. Each batch opens its own Hardgraph session or JPA transaction. Insert wall time includes graph preparation on the worker threads. The one-worker cases use the same timer.

For queries each worker runs the complete workload against the shared 10,000-graph database, with a separate session or entity manager per pass. Workers start together and use reproducible query orders. After one warm-up, three measured passes check every month’s membership and each primary lookup’s timesheet number and minutes. Divide the total queries across all workers by the measured wall time for aggregate throughput. [Concurrent benchmark results](INSERT-PROFILE.md#ten-worker-comparison)
