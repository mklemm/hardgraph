# Timebill 100,000-graph insert profile

The original benchmark took 23.94 s for Hardgraph and 15.61 s for EclipseLink/H2. An instrumented repeat took 25.61 s and 14.31 s respectively. **The two commit paths performed different amounts of synchronous I/O.** Once H2 also forced its database file after each batch, its time rose to 18.97 s. Hardgraph still had measurable costs in reference resolution, schema publication and MVStore page processing.

## Where the time went

| Timed work | Hardgraph | EclipseLink/H2 |
| --- | ---: | ---: |
| 100,000 inserts including transaction boundaries | 25.61 s | 14.31 s |
| Inside the root put or persist loop | 12.19 s | 0.41 s |
| Remaining session and transaction work | 13.41 s | 13.90 s |
| JFR file-force events on the writer thread | 1,000 | 0 |
| Time inside those file forces | 6.51 s | 0 s |

EclipseLink deferred SQL writes until flush at commit, so its 0.41 s persist loop measures registration of new entities. Hardgraph encoded and inserted records while traversing each root. Comparing the two loop times alone would misattribute the difference.

Within Hardgraph's 13.41 s outside the put loop, H2 transaction commit took 5.27 s, the subsequent explicit MVStore commit took 0.003 s, and MVStore sync took 6.53 s. H2 already serialized dirty pages during transaction completion. The final explicit commit is a poor optimization target. The 6.51 s of JFR file forces is included in the 6.53 s sync measurement.

The H2 control kept `WRITE_DELAY=0` and added `CHECKPOINT SYNC` after each committed batch. JFR then recorded 1,000 writer-thread file forces totaling 4.75 s. The workload slowed by 4.66 s, leaving a **6.64 s** difference from the Hardgraph baseline. This control includes the extra SQL statement and transaction. It compares force frequency on this filesystem without establishing identical crash behavior for the two engines.

## Optimization candidates

- **Probe reference types directly.** When traversing a reference, the writer loads the target to check its stored type. An absent target normally takes the exception path before its first insert. Successful loads decode an entire record, including payload bytes. In a temporary MVStore-specific control, a miss returned null and a hit read the stored type from the header. Hardgraph fell from 25.61 s to **22.63 s**, and the put loop fell from 12.19 s to **9.62 s**. Sampled writer allocations attributable to stack-trace construction fell from 2.17 GB to below sampling visibility. This is a localized API change. Preserve exact type arguments, transaction visibility, corruption handling and immutable retry validation. [Reference writer](../objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordWriter.kt) · [MVStore record reader](../store/src/main/kotlin/net/codesup/hardgraph/store/MVSession.kt)
- **Test a smaller MVStore page-split target.** Changing just the target from its 16 KiB default to 4 KiB reduced elapsed time to **22.60 s**, including 3.86 s in H2 transaction commit and 5.47 s in sync. Estimated writer allocations fell from 54.9 GB to **26.4 GB**. Write-buffer growth fell from 20.4 GB to 4.2 GB and page-read allocations from 14.4 GB to 4.6 GB. This is the strongest storage-configuration candidate for these scattered inserts. Measure reopened lookups, scans, file size and larger records before selecting a new default. [MVStore construction](../store/src/main/kotlin/net/codesup/hardgraph/store/MVStoreByteStore.kt)
- **Avoid republishing committed schema revisions.** The benchmark publishes once and continues using its original runtime registry. Each new session collects pending schema changes again. Layout publication appeared in 383 of 3,082 baseline Java execution samples. Binding a fresh runtime registry to the published schema before timing reduced this to 37 of 2,755 samples and elapsed time to **23.90 s**. The put loop stayed at 12.21 s. Track successfully published exact revisions across sessions of the registry, updating that knowledge only after durable commit. Preserve discovery of changed dependencies, rollback and competing-publisher checks. [Pending schema changes](../objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/PendingSchemaChanges.kt) · [Session commit](../objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt)
- **Reduce page and record rewrites.** Baseline writer-thread allocation samples represented an estimated 54.9 GB for Hardgraph and 14.3 GB for JPA. On Hardgraph, 20.4 GB included H2 write-buffer growth and 14.4 GB included page reads. Page serialization appeared in 21.1% of Java execution samples. Hard-reference count updates appeared in 7.3% and attributed 3.7 GB of allocations. The current path locks and decodes the target, changes its count and re-encodes its full record. A candidate is to update the fixed-width count in the existing record bytes under the same lock. That saves codec work but still replaces the MVMap value. Separating counts into their own transactional map would require measuring the additional map writes. [Reference accounting](../objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ReferenceGraph.kt) · [MVStore write path](../store/src/main/kotlin/net/codesup/hardgraph/store/MVSession.kt)
- **Keep the durability contract explicit.** Larger transactions can amortize file forcing if the application can change commit granularity. Group commit is a candidate for concurrent writers if every acknowledged caller waits for the shared force. The single-writer benchmark has no overlapping commits to group. Secondary-index insertion appeared in 3.1% of writer Java execution samples and root pinning in 0.7%. Neither was the dominant sampled CPU path.

## Measurement scope

The runs used the existing indexed Timebill workload, 1,000 transactions of 100 workspace graphs, the same 2 GiB test heap, H2 2.5.252 and OpenJDK 25.0.5 on macOS arm64. Each store was fresh. The smaller benchmark cases preceded the large inserts. JFR recordings used the profile configuration, 3 ms Java/native sampling periods, allocation sampling at 400/s, file-force timing and a marker around each timed batch. Results above filter to those intervals on the benchmark thread. Graph generation, Hardgraph conversion, setup, verification and close are outside them. Elapsed time includes scheduling and GC during the timed intervals. Allocation figures estimate cumulative bytes and execution samples give inclusive stack shares. Those shares overlap. Each control was a separate run, so the elapsed-time differences have run-to-run uncertainty and cannot be added together.

## Implemented reference probe

Two fresh uninstrumented runs of the same benchmark bracketed the reference-probe change. Both used the default 16 KiB MVStore page-split target, the original schema binding, the month index and 1,000 synchronous Hardgraph commits.

| 100,000 workspace graphs | Before probe | After probe |
| --- | ---: | ---: |
| Hardgraph | 24.16 s | 21.29 s |
| EclipseLink/H2 control | 14.32 s | 14.61 s |

Hardgraph took 2.87 s less (11.9% lower elapsed time) in this pair. These runs measure the implemented probe independently of the smaller-page and schema-rebinding experiments.

## Page-split comparison

Both targets used the implemented type probe, the month index and the same 100-graph synchronous transactions. The large workload inserted 600,000 entity records, including 100,000 timesheets. Each month lookup returned roughly 1,667 IDs. Each primary-ID lookup decoded a timesheet and consumed its four days. The scan traversed all object records and returned the stored timesheet records. The file-size measurement is the closed file length before any read workload or manual compaction.

| Measurement | 10,000 graphs, 16 KiB | 10,000 graphs, 4 KiB | 100,000 graphs, 16 KiB | 100,000 graphs, 4 KiB |
| --- | ---: | ---: | ---: | ---: |
| Insert all graphs (s) | 1.83 | 1.46 | 20.59 | 18.10 |
| Month lookup (µs/query) | 16.26 | 17.57 | 141.23 | 151.29 |
| Primary-ID lookup (µs/query) | 23.46 | 12.72 | 17.71 | 15.41 |
| Layout scan (ms) | 16.68 | 21.74 | 188.17 | 260.71 |
| Closed file (GiB) | 0.48 | 0.19 | 6.69 | 2.82 |

The 10,000-graph figures come from one store per target and serve as warm-up. The 100,000-graph figures use two fresh stores per target, reversing the order for the second pair. Inserts and sizes are the means of the two builds. Each read cell is the median of pass averages, with five separate MVStore opens per workload per store. OS file caches were available. These timings exclude open, schema binding, close and verification.

At 100,000 graphs, the 4 KiB target reduced closed file length by 57.9% and insertion time by 12.1%. The full scan took 38.5% longer, with every 4 KiB pass slower than every 16 KiB pass. The primary-ID median favored 4 KiB by 13.0% and the month median favored 16 KiB, with 4 KiB taking 7.1% longer. The individual lookup timings overlapped. For this model, 4 KiB suits space-sensitive write workloads, while 16 KiB remains a useful default for scans.

## Committed layout revision tracking

Two fresh, uninstrumented runs bracketed the change to remember committed revisions across sessions of the same object store. Both runs used the type-only reference probe, the default 16 KiB page-split target, the month index and 1,000 synchronous commits of 100 workspace graphs. The registry remained bound throughout the inserts.

| 100,000 workspace graphs | Before tracking | After tracking |
| --- | ---: | ---: |
| Hardgraph | 20.93 s | 19.17 s |
| EclipseLink/H2 control | 14.66 s | 14.28 s |

Hardgraph took 1.75 s less (8.4% lower elapsed time) in this pair. The JPA control also varied by 0.38 s. The regression tests separately verify that later sessions skip publication of committed revisions and still reject a stale schema head.

## Prepublication versus on demand

Four paired trials per mode used 100,000 graphs, 16 KiB pages, the month index and 1,000 synchronous commits per fresh store. Each mode ran first twice. The table gives arithmetic means after separate 5,000-graph warm-ups.

| Phase | With `publishSchema()` | Without `publishSchema()` |
| --- | ---: | ---: |
| Setup (ms) | 22.293 | 14.316 |
| First 100 graphs (ms) | 11.652 | 11.802 |
| Remaining 99,900 graphs (s) | 18.731 | 18.598 |
| Setup and timed inserts (s) | 18.765 | 18.624 |
| Total elapsed including graph preparation (s) | 19.547 | 19.405 |

| Pair | First mode | With publication, elapsed (s) | Without publication, elapsed (s) |
| --- | --- | ---: | ---: |
| 1 | With | 18.625 | 18.619 |
| 2 | Without | 18.731 | 18.317 |
| 3 | Without | 20.168 | 19.915 |
| 4 | With | 20.664 | 20.770 |

Setup starts before the store opens and ends after index creation. Insert timers cover session acquisition, writes and commit. Total elapsed includes generating and converting the graphs. All month buckets were checked after timing. Index creation itself publishes required layout dependencies in both modes, so the on-demand case already has part of the schema before the first insert.

Prepublication added setup time in all four pairs (5.9–10.8 ms). Its average first-batch saving was 0.15 ms. Steady-state timing favored each mode twice. Total elapsed averaged 0.14 s longer with prepublication (0.7%), and individual paired differences ranged from 0.11 s faster to 0.41 s slower. This workload showed no consistent insertion speedup from publishing the full model upfront.

## Explicit versus automatic publication mode

Four paired trials per mode used fresh 16 KiB MVStores, the standard bootstrap (including `ArrayList`), the same prepublished Timebill model and the month index. Each mode warmed up with 5,000 graphs before measurement and ran first in two pairs. Each trial inserted 100,000 graphs in 1,000 synchronous commits and verified all 60 month buckets after timing.

| Phase, mean of four trials | Automatic | Explicit |
| --- | ---: | ---: |
| Setup | 31.359 ms | 30.685 ms |
| First 100 graphs | 10.698 ms | 12.332 ms |
| Remaining 99,900 graphs | 18.700 s | 18.590 s |
| All timed inserts | 18.711 s | 18.602 s |
| Elapsed including setup and graph preparation | 19.534 s | 19.414 s |

| Pair | First mode | Automatic insert time | Explicit insert time |
| --- | --- | ---: | ---: |
| 1 | Automatic | 18.447 s | 18.305 s |
| 2 | Explicit | 18.270 s | 18.329 s |
| 3 | Automatic | 18.546 s | 18.588 s |
| 4 | Explicit | 19.581 s | 19.185 s |

Each mode had the shorter insert time in at least one pair. These measurements show no consistent throughput gain from requiring explicit publication.

## Write profile after explicit schema publication

A fresh JFR recording used explicit publication, a prepublished Timebill model, the month index, 16 KiB pages, the default 16 MiB MVStore read cache, and a 2 GiB test heap. A separate 5,000-graph store warmed the writer before the 100,000-graph run. The 1,000 measured transactions each inserted 100 graphs and synchronously committed. Batch timing excludes graph preparation, store setup, verification of the 60 month buckets, and close.

| Writer wall time | Seconds |
| --- | ---: |
| All timed batches | 20.63 |
| Inside the 100,000 root puts | 9.15 |
| Inside the 1,000 session commits | 11.42 |
| File force, included in commit | 6.50 |

The 1,000 writer-thread file-force events averaged 6.50 ms. The remaining 4.92 s inside commit includes transaction finalization, page serialization and file writes. The instrumented total includes profiler overhead. The previous uninstrumented explicit-mode mean was 18.60 s.

| Stack in the writer | Java execution samples | Estimated allocation |
| --- | ---: | ---: |
| MVStore chunk serialization | 23.5% | 17.40 GB |
| H2 write-buffer growth, within serialization | 5.1% | 17.25 GB |
| Reference type probe | 10.4% | 10.59 GB |
| Page reads within those probes | 6.7% | 10.53 GB |
| Retaining hard references | 8.0% | 2.69 GB |
| Secondary-index insert | 3.2% | 1.78 GB |
| Schema dependency collection | 0.2% | <0.01 GB |

Shares are inclusive stacks from 2,525 Java execution samples on the benchmark thread during the measured batches. The allocation estimates use 8,150 weighted JFR samples representing 47.48 GB. File forces are measured durations. Native and Java samples have separate denominators. Object-record encoding includes recursive child writes and their storage calls, so its inclusive share cannot be interpreted as time spent converting properties into bytes.

### 16 KiB controls

Each unprofiled control ran two adjacent pairs of fresh 100,000-graph stores in reversed order, after a 5,000-graph warm-up per setting. All controls kept the 100-graph transaction size, synchronous commit, explicit publication, 16 KiB page target, 2 GiB heap and month index. The comparisons use the insert timer within each pair.

| Control | Pair 1, standard → candidate | Pair 2, candidate → standard | Mean change in insert time |
| --- | ---: | ---: | ---: |
| H2 chunk-buffer reuse limit, 4 → 16 MiB | 18.255 → 16.731 s | 16.325 → 18.022 s | −8.9% |
| MVStore read cache, 16 → 128 MiB | 17.428 → 18.684 s | 17.936 → 17.634 s | +4.4% |
| Reference-count retain, full record → fixed header | 17.266 → 17.096 s | 17.123 → 17.196 s | -0.7% |

**The strongest candidate is chunk serialization during MVStore commit.** In H2 2.5.252, `FileStore.releaseWriteBuffer` only returns buffers up to 4 MiB to its pool. `WriteBuffer` has a corresponding 4 MiB reuse limit in its growth and clear paths. During a large commit, growth allocates a new heap buffer and copies the serialized prefix. The two-pair experiment changed only those reuse limits in a benchmark-only H2 build. The page target, read cache, file format and force frequency stayed fixed. Stock H2 exposes its read cache size through the builder. The chunk-buffer reuse limit is internal.

A second JFR recording with the higher reuse limit attributed **0.012 GB** of writer allocations to `WriteBuffer.grow`, down from **17.25 GB** in the original recording. Both recorded exactly 1,000 file forces, totaling 6.57 s and 6.50 s respectively. The allocation estimates come from separate profiled runs. The elapsed-time comparison comes from the order-reversed pairs without JFR. An upstream experiment with a bounded reusable buffer, including limits on aggregate retained capacity for multiple stores, is justified by these results. The larger read cache slowed both pairs on this workload.

The Hardgraph-only reference-count control kept the target row lock, multiplicity grouping, overflow check and transactional map replacement. It copied the stored bytes and updated the eight-byte count in the header, bypassing full payload decoding and re-encoding for retain operations. It checked the six incoming references on the shared task in the first, middle and last graphs of each store. Mean insert time moved from 17.23 s to 17.11 s. This prototype only exercised valid insert records. A production change would also need to preserve corruption detection, retry handling and rollback behavior.

### Does EclipseLink account for the file-force difference?

A separate plain-JDBC control used the same H2 2.5.252 file backend and `WRITE_DELAY=0`, with a fresh database for each variant. It inserted 100,000 distinct primary keys in 1,000 committed batches and verified the row count. JFR recorded file forces on all JVM threads from the first batch through the last commit, including any explicit checkpoint. Schema creation and database close were outside the recording.

| JDBC control | File forces on writer thread | File forces on all threads |
| --- | ---: | ---: |
| Commit each batch | 0 | 0 |
| Commit and execute `CHECKPOINT SYNC` each batch | 1,000 | 1,000 |

EclipseLink's persistence context can defer SQL until flush. H2 determines when to force the file. In the bundled version, `Database.setWriteDelay` sets the MVStore auto-commit delay. `CHECKPOINT SYNC` calls `Database.sync()`, whose storage path flushes changes and explicitly calls `MVStore.sync()`. Hardgraph explicitly calls that method in each durable commit. The JDBC control isolates this behavior using one table. It measures force calls during insertion and does not establish power-loss behavior. [Jakarta Persistence flush semantics](https://jakarta.ee/specifications/persistence/3.2/apidocs/jakarta.persistence/jakarta/persistence/EntityManager.html)

## Matched commit force policies

Each backend inserted the same 100,000 indexed Timebill graphs into a fresh 16 KiB store in 1,000 transactions. Both policies received a 5,000-graph warm-up per backend. The two measured pairs per policy reversed the backend order. Timings include session acquisition, graph writes, commit and the H2 checkpoint when enabled. Graph preparation, schema/index setup, result checks and close are outside the timer. JFR counted forces on the database file across all JVM threads during insertion.

| Policy | First backend | Hardgraph | JPA/H2 |
| --- | --- | ---: | ---: |
| No explicit force | Hardgraph | 12.934 s | 13.814 s |
| Per commit | Hardgraph | 18.367 s | 18.323 s |
| Per commit | JPA/H2 | 19.192 s | 18.305 s |
| No explicit force | JPA/H2 | 13.648 s | 13.651 s |

| Mean of two runs | Hardgraph | JPA/H2 | File forces per backend per run |
| --- | ---: | ---: | ---: |
| Per commit | 18.779 s | 18.314 s | 1,000 |
| No explicit force | 13.291 s | 13.733 s | 0 |

H2 used `PAGE_SIZE=16384;WRITE_DELAY=0` in both modes. Its forced run issued a separate timed `CHECKPOINT SYNC` after each committed batch. Hardgraph used its stock MVStore dependency and prepublished schema. Each run verified the expected timesheet count. The experiment matches observed force frequency. It does not establish equivalent crash recovery guarantees.

## Chunk-buffer reuse with the stock H2 dependency

A temporary Hardgraph adapter subclassed H2 2.5.252’s `SingleFileStore` and supplied an opened instance to `MVStore.Builder.adoptFileStore`. It kept one released `WriteBuffer` with a current capacity above 4 MiB and at most 16 MiB in an atomic per-store slot. On checkout it cleared the underlying `ByteBuffer` directly, preserving its grown capacity. Ordinary buffers used H2’s existing pool. In a separate smoke test the adapter reused a 6.75 MiB buffer three times and a standard MVStore reader verified all 28,000 records after reopen.

Both implementations used the same unmodified H2 JAR, fresh stores, 16 KiB pages, prepublished schema, the month index, and 1,000 forced commits for 100,000 graphs. Each received a separate 5,000-graph warm-up. All month-bucket counts passed after timing.

| Order | Default | Adapter |
| --- | ---: | ---: |
| Default first | 18.347 s | 17.036 s |
| Adapter first | 18.540 s | 16.324 s |
| Mean | 18.443 s | 16.680 s |

The adapter reduced mean insert time by 9.6% in these two pairs. This is a feasibility result. A production adapter should preserve file ownership and open-failure cleanup, limit retained memory per store, and test buffer checkout and release when writes overlap. An upstream setting would allow Hardgraph to use the ordinary file-store implementation.

## Production chunk-buffer adapter at 16 KiB

The production adapter was enabled for all Hardgraph runs. The matched-policy benchmark used stock H2 2.5.252 for both backends, the month index, fresh stores and 100,000 graphs per run. Each policy had a 5,000-graph warm-up per backend and two measured pairs in reversed backend order. The timer includes all 1,000 commits. JFR verified 1,000 database file forces per forced run and zero per unforced run.

| Commit policy | First backend | Hardgraph | JPA/H2 |
| --- | --- | ---: | ---: |
| No explicit force | Hardgraph | 11.676 s | 13.897 s |
| Force | Hardgraph | 16.985 s | 18.359 s |
| Force | JPA/H2 | 18.181 s | 18.152 s |
| No explicit force | JPA/H2 | 11.908 s | 13.670 s |

| Mean of two runs | Hardgraph | JPA/H2 | Previous Hardgraph mean |
| --- | ---: | ---: | ---: |
| Force | 17.583 s | 18.256 s | 18.779 s |
| No explicit force | 11.792 s | 13.784 s | 13.291 s |

The previous means are from the earlier matched-force benchmark before integration. The two benchmark sessions ran separately. The order-reversed adapter experiment above provides the within-session comparison.

## Original comparison rerun with the production adapter

All six cases in `TimebillBenchmark.workloads` passed using fresh stores. Both backends committed batches of 100 graphs with the month index active. Hardgraph used 16 KiB pages and forced each commit. JPA/H2 used its original `WRITE_DELAY=0` configuration and ordinary commits. Queries used the 10,000-graph dataset, with one warm-up pass followed by three measured passes.

| Workload | Hardgraph first run | Hardgraph rerun | JPA/H2 first run | JPA/H2 rerun |
| --- | ---: | ---: | ---: | ---: |
| Insert 1,000 graphs | 0.314 s | 0.223 s | 0.382 s | 0.387 s |
| Insert 10,000 graphs | 1.915 s | 1.402 s | 1.298 s | 1.307 s |
| Insert 100,000 graphs | 23.942 s | 17.413 s | 15.615 s | 14.118 s |
| Month-index lookup | 12.39 µs | 11.89 µs | 123.23 µs | 127.48 µs |
| Primary-ID lookup | 23.39 µs | 24.23 µs | 126.96 µs | 124.00 µs |

Insert times exclude setup and graph construction. Lookup times are per operation. The tests verified month memberships and the loaded timesheet values. Each insert result is one run, and the historical difference includes all intervening changes.

## Original workloads with the adapter enabled and commit forcing disabled

Run `./gradlew :timebill-fixture:benchmark --tests '*.TimebillBenchmark.workloadsWithoutCommitForce'`. Both backends used fresh indexed databases and committed batches of 100 graphs. Hardgraph used the production chunk-buffer adapter, 16 KiB pages and `forceOnCommit = false`. JPA/H2 retained the original JDBC configuration with `WRITE_DELAY=0` and ordinary commits. All six benchmark cases passed. JFR verified zero database-file forces during Hardgraph insertion at each graph count.

| Workload | Hardgraph | JPA/H2 |
| --- | ---: | ---: |
| Insert 1,000 graphs | 0.189 s | 0.395 s |
| Insert 10,000 graphs | 0.905 s | 1.318 s |
| Insert 100,000 graphs | 11.931 s | 14.866 s |
| Month-index lookup | 11.796 µs | 125.972 µs |
| Primary-ID lookup | 24.795 µs | 125.866 µs |

Insert measurements are single runs. Lookup times are means over 180 month-index queries and 1,536 primary-ID queries on the 10,000-graph dataset after one warm-up pass. All query result checks passed.

## Ten-worker comparison

The bounded chunk-buffer adapter was active with 16 KiB pages and `forceOnCommit = false`. JPA/H2 used `WRITE_DELAY=0` with ordinary commits. One or ten workers accessed a single shared file per case. For inserts the workers divided the total graph count evenly, each committing 100 disjoint graphs per transaction. Wall time runs from a common start signal until every worker completes, including graph generation, Hardgraph conversion, transactions and commit. Setup and verification are outside the timer. The original single-thread benchmark excluded preparation, so these comparisons use a fresh single-worker control with the same timing scope.

| Total graphs | Hardgraph, 1 worker | Hardgraph, 10 workers | JPA/H2, 1 worker | JPA/H2, 10 workers |
| --- | ---: | ---: | ---: | ---: |
| 1,000 | 0.227 s | 0.100 s | 0.413 s | 0.126 s |
| 10,000 | 1.022 s | 0.801 s | 1.273 s | 0.631 s |
| 100,000 | 13.472 s | 13.886 s | 14.384 s | 11.859 s |

Each query worker performed 60 month-index queries and 512 primary-ID queries per pass on the shared 10,000-graph dataset. One warm-up preceded three measured passes. The ten-worker numbers include 1,800 month queries and 15,360 primary queries. Throughput is aggregate queries per second, excluding result verification.

| Query | Hardgraph, 1 worker | Hardgraph, 10 workers | JPA/H2, 1 worker | JPA/H2, 10 workers |
| --- | ---: | ---: | ---: | ---: |
| month | 61,213 | 369,490 | 7,728 | 31,254 |
| primary | 34,391 | 168,259 | 7,968 | 38,377 |

All 12 cases passed, including row or index counts, exact month memberships and primary lookup values. JFR observed zero database-file forces during every Hardgraph insert run. There was one insert trial per configuration, with the one-worker case first at each size.
