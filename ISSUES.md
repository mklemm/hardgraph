# Hardgraph architecture review

**Overall rating — 7/10, up from 6/10.** Hardgraph is above average for an early-stage persistence library. The scale is the same engineering judgment used in the previous review. A 5 denotes a coherent prototype whose guarantees depend on caller discipline. An 8 requires transaction isolation, graph integrity and provider substitution across implementations and failure paths. The higher score reflects competing-publisher rollback, stable inherited property identity, and regression coverage across store reopen and external providers. Three public operations can still defeat schema retention, immutable revision identity or transaction ownership. Those gaps keep the rating below 8. The comparison is qualitative and uses no industry percentile.

The strongest decision is the split between the exact schema revision stored on each record, the wire layout used to interpret its bytes, and the runtime binding used to build an instance. A declaration can evolve without necessarily changing the decoder. Recursive content descriptors and versioned provider IDs also solve a real extension problem. External-provider reopen tests exercise the boundary from a consumer’s perspective. These choices put the model ahead of the operational guarantees underneath it. [Wire-layout tests](store/src/test/kotlin/net/codesup/hardgraph/store/WireLayoutTest.kt) · [External generic provider tests](store/src/test/kotlin/net/codesup/hardgraph/store/SeriesProviderTest.kt) · [Recursive content tests](store/src/test/kotlin/net/codesup/hardgraph/store/RecursiveContentTest.kt)

**Scope and severity.** This review follows schema publication, object reads and writes, MVStore transactions, and custom provider binding in the working tree. The findings describe source-level behavior. Concurrency findings distinguish reproduced failures from scenarios inferred from the code. **severe** means a public path can compromise identity, stored graph integrity or transaction ownership. **medium** means a supported use case has a material correctness, scalability or extensibility limit. **minor** means a narrower contract discrepancy with a localized fix. Intentionally excluding properties the builder considers irrelevant and requiring executable providers at boot are design choices. [Project concept](CONCEPT.md)

## Current findings

The review used the working tree, including the staged M1 and M2 changes. The full Gradle suite passed (141 tests). The failure scenarios below follow from the cited source paths. The suite establishes the baseline for existing guarantees. The proposed regression cases describe additional coverage.

### Metadata model

**M3 · severe · A metadata delete can strand a committed object.** A record header names an exact layout revision, but the reference graph counts edges within a partition. A public metadata session can delete that revision while its object remains pinned in the objects partition. Deleting an older layout can also break a successor’s predecessor chain because metadata encoding skips outgoing-edge tracking. The head index handles removal of a head, but cannot establish whether deleting the record is safe. The wire-layout test helper already exercises the public delete operation and then replaces the record. Stopping after the delete leaves a fresh reader without the descriptor. [Record writer](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordWriter.kt) · [MVStore deletion](store/src/main/kotlin/net/codesup/hardgraph/store/MVSession.kt) · [Test helper](store/src/test/kotlin/net/codesup/hardgraph/store/WireLayoutTest.kt)

**Proposal.** Make published layout revisions append-only in normal sessions, enforcing the rule at the byte-store boundary as well. Keep fixture rewrites behind a test helper. If schema pruning becomes necessary, give it a transaction that verifies reachability from record headers, type arguments, wire anchors and other layouts. Verify that deleting a referenced historical layout is rejected and both object revisions still decode after reopening.

### Storage engine interface

**S7 · severe · Raw writes can replace an immutable revision.** `ByteStoreSession.store` allows a second payload and even a different type under the same ID when the existing revision has no outgoing hard references. An incoming reference or root pin does not prevent replacement. A hard reference to a leaf can therefore acquire a different value without any change to the parent or its target ID. A session that already cached the leaf can disagree with a fresh reader. [Byte-store contract](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStoreSession.kt) · [MVStore implementation](store/src/main/kotlin/net/codesup/hardgraph/store/MVSession.kt)

**Proposal.** Route normal raw writes through immutable insertion with an equality check on collision, as the graph writer already does. Move intentional record corruption to a test-only fixture. Test an identical retry and a conflicting replacement of a referenced leaf, then reopen and verify the original leaf and incoming count.

**S8 · medium · Unreachable hard-reference cycles retain storage indefinitely.** Two nodes that point to each other each have a positive incoming count. Releasing their last external pin or deleting their sole external parent leaves both counts positive. Repeated deletion cannot collect them. Cycles now round-trip through production builders, so this limitation matters to applications that create and retire graphs. [Reference counting](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ReferenceGraph.kt) · [Cycle tests](store/src/test/kotlin/net/codesup/hardgraph/store/CyclicObjectGraphTest.kt)

**Proposal.** Keep reference counting for ordinary deletes. Add an explicit collection operation that traces hard edges from pins on a consistent snapshot and rechecks reachability or excludes concurrent writers before sweeping. Define the treatment of deliberately unpinned standalone roots. Test a cycle reachable from a second pin, then release that pin and verify collection and rollback.

**S9 · medium · JTA can silently reuse the wrong runtime model.** The transaction registry key contains only the byte store. Two differently configured `ObjectStore` facades over the same backend in one ambient transaction receive the first facade’s managed session, including its class registry and codec bindings. Which facade is accessed first can determine how the second decodes a record. [JTA session lookup](hardgraph-jta/src/main/kotlin/net/codesup/hardgraph/jta/JtaObjectStore.kt) · [JTA tests](hardgraph-jta/src/test/kotlin/net/codesup/hardgraph/jta/JtaByteStoreTest.kt)

**Proposal.** Retain one enlisted resource per backend. Record the owning model on it and reject a second incompatible facade before access, or support distinct typed contexts with shared transaction completion. Test two models over the same backend in both access orders.

### Codec model

**C5 · medium · Record length checks depend on the read path.** A direct read of a string uses a stream decoder that allocates the declared UTF-8 byte count before checking whether the record contains that many bytes. A scan uses a buffer decoder that checks the remaining bytes first. A short damaged record with a large positive length can therefore cause a large allocation during a direct lookup. The trailing-byte check runs after decoding. [Read paths](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordReader.kt) · [Stream decoder](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/stream/DataInputDataSource.kt) · [Buffer decoder](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/buffer/ByteBufferDataSource.kt)

**Proposal.** Decode in-memory record payloads through a common bounded source. Validate lengths before allocating and give malformed framing a consistent transaction outcome. Use a short record with an overstated length to compare direct reads, scans and schema-only reads.

**C6 · minor · Class literals do not round-trip across JVM naming conventions.** The standard `KClass` codec writes Kotlin’s qualified name and passes it to `Class.forName` on read. A nested class has a dotted Kotlin name and a JVM binary name containing `$`. Scalars such as `Int::class` also need an explicit primitive mapping. Structural reads return the stored string, so they can pass even when a typed read fails. [Standard scalar registration](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServiceBootstrap.kt) · [Structural scalar reader](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/StoredPayloadReader.kt)

**Proposal.** Define the class-literal representation using JVM binary names and primitive tags, and resolve it through the runtime binding’s class loader without initializing the class. Verify reopened typed and structural reads for a nested class, a primitive and an array.

### Registration interface and pluggable custom types

**R3 · severe · A codec can complete its caller’s transaction.** The public `CodecContext.storeSession` exposes `commit()` and `rollback()` to an external provider. An encoder can write a child, commit the byte transaction, then throw before the parent and pending schema have been written. Marking the transaction rollback-only in the outer writer is then too late. The existing failed-graph-write regression covers a throwing encoder while the transaction is still owned by the session. [Codec context](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/CodecContext.kt) · [Session completion](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt) · [Graph write regressions](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

**Proposal.** Give providers a transaction-scoped interface for nested values, references and slot binding. Keep completion on the owning session or JTA resource. Compile the external provider fixtures against the narrowed API and retain the throw-after-child rollback test.

## Priority

Address R3 and S7 first to close the public ways around transaction ownership and revision immutability. M3 is equally severe and can be fixed independently by making published metadata append-only. S8 calls for a collection policy decision. S9, C5 and C6 each have a localized implementation and regression case.

## Previous findings

All fourteen findings from the first review remain resolved. Their original IDs and verification notes follow.

## Metadata model

### M1 · resolved · Property identity survives declared and inherited renames

Each persistent property has a local UUID scoped to the declaring class history. On the declaring class, `property(Account::displayName) { renamedFrom("name") }` carries the predecessor’s ID, storage configuration and wire position into the new revision. Inherited slots reference qualified IDs in wire order. Historical reads use the exact stored field type and the current accessor for that ID. Schema-only reads retain the field names of the recorded revision. [Property builder](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/PropertyLayoutBuilder.kt) · [Inherited field resolution](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/InheritedProperties.kt)

A pure rename creates a schema revision that shares the previous wire layout. Once published, the rename hint can be omitted. Reopen tests exercise both old and new subclass records, conflicting hints, and appending a declared field after inherited wire slots. [Wire layout tests](store/src/test/kotlin/net/codesup/hardgraph/store/WireLayoutTest.kt)

### M2 · resolved · Schema publication advances a transactional history head

MVStore indexes each class history’s head and maintains a unique class-name lookup. Publication checks the expected predecessor under a transactional row lock. The head, name claim, layout record and pending object writes commit together. Repeating the current revision verifies the immutable record. A competing successor or conflicting initial history aborts publication. The commit path uses indexed lookups in its existing transaction. Full schema inspection still enumerates historical records. [MVStore index](store/src/main/kotlin/net/codesup/hardgraph/store/MVSchemaHeads.kt) · [Commit path](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt)

Two publishers starting from the same predecessor race to commit different successors. After reopening, both index lookups return the winner, and the losing layout and object are absent. A separate test checks that explicit publication uses one transaction and performs no layout scan. [Publication tests](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

## Storage engine interface

### S1 · resolved · Byte-store callers own separate transactions

`ByteStore` now opens explicit sessions. MVStore and the in-memory fixture both keep record operations, commit and rollback on those sessions. Reading a schema through an existing session leaves its transaction open. The MVStore isolation test verifies that one session can roll back while another still has a pending write, and that the surviving write persists after commit and reopen. [ByteStore](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStore.kt) · [MVStore isolation tests](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

### S2 · resolved · Deletion releases hard references transactionally

Each object revision records its outgoing hard-reference occurrences and incoming count. Deleting a revision releases its pin. An unpinned revision with zero incoming references is collected, releasing its children in the same transaction. Repeated deletes and identical inserts preserve counts. Soft references do not retain a revision. The reader distinguishes a missing root from a missing hard-reference target and reports both IDs for a dangling edge. Unreachable cycles still require a separate collection pass. [Collection algorithm](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ReferenceGraph.kt) · [MVStore rollback and reopen tests](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

### S3 · resolved · Session enrollment and store shutdown share one lock

MVStore checks that the store is open, begins the transaction and registers the session under one lifecycle lock. Shutdown marks the store closed and snapshots enrolled sessions under that same lock, then releases it before rolling them back. A concurrent open either enrolls in time for shutdown or receives the closed-store error. [MVStoreByteStore](store/src/main/kotlin/net/codesup/hardgraph/store/MVStoreByteStore.kt)

The regression reproduced a session whose transaction was still open after the database had closed. It races eight session openers with shutdown, verifies that every returned session is already closed, and reopens the file to check that a pending write was rolled back. [Concurrent open and close test](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

### S4 · resolved · Byte-store transactions select partitions per operation

`ByteStore.session()` opens one transaction spanning both partitions. Record operations default to objects and accept an explicit metadata partition. The typed `ObjectStore.session(partition)` still uses its argument to select the appropriate codecs. The regression stores distinct payloads under the same revision ID in one commit, rolls back deletions from both partitions, and checks both payloads after reopening. [Byte-store contract](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStoreSession.kt) · [MVStore partition test](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

### S5 · resolved · Exact-type scans match the full argument tree

`findAll(StoredType)` compares the layout revision and the complete ordered tree of stored type arguments. An empty argument list matches only records with no arguments. `findAllByLayout(layoutId)` selects every instantiation of that exact revision and decodes each record using its own header. Class-based codec scans use this layout-wide path. The reopen test distinguishes two boxes whose arguments differ only in the element type of a nested list. [Byte-store scan contract](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStoreSession.kt) · [Regression test](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt)

### S6 · resolved · Both backends report collected revision IDs

The byte-store delete contract returns the IDs physically removed, including descendants. MVStore and the memory fixture share the traversal. Sessions use the result to evict collected instances from the read cache. [ByteStoreSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStoreSession.kt)

## Codec model

### C1 · resolved · Failed graph writes mark the transaction rollback-only

Object and metadata codecs share a rollback-only marker on the byte-store transaction. An exception during record encoding, insertion, or root pinning preserves the first failure. A subsequent commit rolls back the entire transaction, including earlier successful writes. JTA also marks the ambient transaction rollback-only. The regression writes a child from a custom parent encoder, throws, catches the error and attempts to commit. After reopening, both partitions are empty. [Record writer](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordWriter.kt) · [MVStore regression](store/src/test/kotlin/net/codesup/hardgraph/store/MVStoreByteStoreTest.kt) · [JTA regression](hardgraph-jta/src/test/kotlin/net/codesup/hardgraph/jta/JtaByteStoreTest.kt)

### C2 · resolved · Builders can expose an instance for cyclic references

The writer reserves the revision ID before encoding children and batches inserts when it encounters a back-reference. The store inserts the revisions before retaining their hard edges. A builder can expose its final instance before decoding children. Successful graph reads promote their instances to the session cache. Constructor-only builders report the path to a back-reference they cannot construct. Reclamation of unreachable hard cycles is tracked separately under S2. [Builder contract](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectBuilder.kt) · [Reopen and failure tests](store/src/test/kotlin/net/codesup/hardgraph/store/CyclicObjectGraphTest.kt)

### C3 · resolved · Concurrent sessions share revision IDs for live instances

The default layout identity manager uses weak keys compared by JVM reference identity. Lookup, ID generation, explicit assignment and reference-queue cleanup share a per-manager lock. Concurrent implicit lookups of one live instance through the same manager return the same full revision ID. Writes to that revision still follow the storage engine’s transaction conflict rules. Equal but distinct instances receive separate histories. Collected instances release their keys and IDs on the next table access. [ReferenceTableIdentityManager](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/impl/ReferenceTableIdentityManager.kt) · [Identity and cleanup tests](objectio/src/test/kotlin/net/codesup/hardgraph/objectio/codecs/ReferenceTableIdentityManagerTest.kt)

The instance-to-ID association is independent of transaction commit. Retrying a rolled-back implicit write with the same live instance reuses its ID. An explicit write still rebinds the instance when the writer assigns the supplied revision, and rollback discards the stored write while preserving that association. [Concurrent session and rollback tests](store/src/test/kotlin/net/codesup/hardgraph/store/ConcurrentIdentityTest.kt)

### C4 · resolved · Trailing record bytes mark the transaction rollback-only

Direct reads and scans verify that the codec consumed the entire record before assigning the revision ID or retaining the decoded instance. Trailing bytes raise an error with the record ID, layout ID and unread byte count. The transaction retains the first rollback cause. Catching the read error and attempting to commit discards pending writes. [ObjectRecordReader](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordReader.kt) · [Direct read, query and scan regression tests](objectio/src/test/kotlin/net/codesup/hardgraph/objectio/codecs/RecordPayloadValidationTest.kt)

## Registration interface and pluggable custom types

### R1 · resolved · Codec factories declare whether they accept unbound stars

`CodecFactory.acceptsUnboundStarProjections` defaults to false. Simple codec factories opt in, and the override factory forwards its delegate’s policy. When an opted-in codec handles a star-projected type, its binding preserves the original type arguments and passes an empty list of argument delegates. For a reference to a class history, the reader checks the factory selected by the target record’s exact layout revision. The history head’s provider can be absent. [Codec factory contract](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/CodecFactory.kt) · [Decorated codec reopen test](store/src/test/kotlin/net/codesup/hardgraph/store/LayoutProviderTest.kt)

### R2 · resolved · Property storage kinds follow declared type argument paths

The property DSL applies storage kinds to the root or any nested argument by zero-based path. Map keys, map values and custom generic arguments use the same type-reference builder. Restoring a schema preserves these choices. [PropertyLayoutBuilder](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/PropertyLayoutBuilder.kt) · [Schema restoration tests](objectio/src/test/kotlin/net/codesup/hardgraph/objectio/codecs/MetadataBootstrapTest.kt)
