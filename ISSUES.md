# Hardgraph architecture review

**Overall rating — 7/10, up from 6/10.** Hardgraph is above average for an early-stage persistence library. The scale is the same engineering judgment used in the previous review. A 5 denotes a coherent prototype whose guarantees depend on caller discipline. An 8 requires transaction isolation, graph integrity and provider substitution across implementations and failure paths. The higher score reflects competing-publisher rollback, stable inherited property identity, and regression coverage across store reopen and external providers. Session owners now control transaction completion during provider calls. JTA now enforces the runtime model selected by the first access to each byte store in a transaction. The comparison is qualitative and uses no industry percentile.

The strongest decision is the split between the exact schema revision stored on each record, the wire layout used to interpret its bytes, and the runtime binding used to build an instance. A declaration can evolve without necessarily changing the decoder. Recursive content descriptors and versioned provider IDs also solve a real extension problem. External-provider reopen tests exercise the boundary from a consumer’s perspective. These choices put the model ahead of the operational guarantees underneath it. [Wire-layout tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/WireLayoutTest.kt) · [External generic provider tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/SeriesProviderTest.kt) · [Recursive content tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/RecursiveContentTest.kt)

**Scope and severity.** This review follows schema publication, object reads and writes, MVStore transactions, and custom provider binding in the working tree. The findings describe source-level behavior. Concurrency findings distinguish reproduced failures from scenarios inferred from the code. **severe** means a public path can compromise identity, stored graph integrity or transaction ownership. **medium** means a supported use case has a material correctness, scalability or extensibility limit. **minor** means a narrower contract discrepancy with a localized fix. Intentionally excluding properties the builder considers irrelevant and requiring executable providers at boot are design choices. [Project concept](CONCEPT.md)

## Current findings

The review used the working tree, including the staged M1 and M2 changes. The full Gradle suite passed after S8 (154 tests). The failure scenarios below follow from the cited source paths. The suite establishes the baseline for existing guarantees. The proposed regression cases describe additional coverage.

### Metadata model

**M3 · resolved · Published layout revisions are append-only.** Both byte-store implementations recognize layout records by their metadata partition and bootstrap type history. Explicit deletion fails for historical and current revisions. Releasing the last incoming hard edge updates the count and preserves the layout, even when it is unpinned. A raw write to an existing layout accepts only an identical revision. The schema head no longer needs a deletion or rewind path. [Byte-store contract](core/src/main/kotlin/net/codesup/hardgraph/core/store/ByteStoreSession.kt) · [Graph collection](core/src/main/kotlin/net/codesup/hardgraph/core/store/ReferenceGraph.kt) · [MVStore](mvstore/src/main/kotlin/net/codesup/hardgraph/mvstore/MVSession.kt)

The regression commits two objects under successive layouts, attempts deletion and replacement through the byte-store API, commits after the rejections and reopens the file. Both headers still name their exact revisions and both objects decode. Schema-evolution fixtures now seed the simulated historical class names in a fresh store. [Reopen regression](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/LayoutEvolutionTest.kt) · [Evolution fixtures](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/WireLayoutTest.kt)

### Storage engine interface

**S7 · resolved · Raw writes preserve immutable revisions.** Both byte stores implement raw writes through the same atomic insertion contract used for graphs. An existing ID accepts a retry when the full stored type and payload match and the record has no outgoing hard edges. It retains its current pin and incoming count. A different type, different bytes or an existing edge list raises a conflict. [Byte-store contract](core/src/main/kotlin/net/codesup/hardgraph/core/store/ByteStoreSession.kt) · [Revision comparison](core/src/main/kotlin/net/codesup/hardgraph/core/store/StoredObject.kt)

The MVStore regression commits a parent and a pinned leaf, retries the raw write, catches each conflict and commits. After reopening, following the parent returns the original leaf with its pin and incoming count of one. A separate in-memory regression exercises identical and conflicting inserts staged before another session commits the leaf and its hard reference. [MVStore reopen test](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/ReferenceCountingTest.kt) · [Overlapping in-memory writes](core/src/test/kotlin/net/codesup/hardgraph/core/codecs/MemoryStoreTest.kt)

**S8 · resolved · Explicit collection reclaims unreachable hard-reference cycles.** `ObjectStore.collectGarbage()` owns an exclusive byte-store transaction. It follows exact hard-reference IDs from pinned object revisions and removes all unreachable object revisions, including standalone unpinned writes. Each edge from a removed revision to a survivor releases one incoming reference. Collection leaves the metadata partition intact and reports the number removed after commit. Ordinary deletion continues to collect by reference count. [Reachability and sweep](core/src/main/kotlin/net/codesup/hardgraph/core/store/ReferenceGraph.kt) · [MVStore maintenance](mvstore/src/main/kotlin/net/codesup/hardgraph/mvstore/MVStoreByteStore.kt)

Regressions cover a rooted cycle becoming unreachable, duplicate edges to a pinned leaf, a soft reference to an unpinned target, concurrent pinning, failed collection, rollback and reopen. [MVStore regressions](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/GarbageCollectionTest.kt) · [Failed sweep regression](core/src/test/kotlin/net/codesup/hardgraph/core/codecs/MemoryStoreTest.kt)

**S9 · resolved · Each enlisted byte store binds one runtime model per transaction.** The JTA adapter keys the enlisted session by byte-store instance. On reuse it checks the identity of both the class registry and the codec registry. A facade sharing those registries receives the original managed session. A different model raises an error before opening a second session or enlisting a resource. The original owner can continue and commit. [JTA session lookup](jta/src/main/kotlin/net/codesup/hardgraph/jta/JtaObjectStore.kt)

The Narayana regression exercises both access orders in successive transactions over the same byte store. Each transaction opens one byte-store session, rejects a read through the conflicting facade, and commits through the coordinator. Both receipts decode after reopening. [JTA regression](jta/src/test/kotlin/net/codesup/hardgraph/jta/JtaByteStoreTest.kt)

### Codec model

**C5 · resolved · Record readers check byte lengths before allocation.** Direct lookups, scans and schema-only reads use the same bounded byte-buffer source. Strings and length-prefixed byte arrays validate the prefix against the bytes remaining in the record before allocating. MVStore also bounds the outgoing hard-reference count before allocating its header list. A negative length or buffer underflow during a session read marks the transaction rollback-only. A standalone schema-only read reports the framing error directly. [Bounded source](core/src/main/kotlin/net/codesup/hardgraph/core/buffer/ByteBufferDataSource.kt) · [Typed reader](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/ObjectRecordReader.kt) · [Schema reader](core/src/main/kotlin/net/codesup/hardgraph/core/meta/persistent/StoredPayloadReader.kt)

The regressions supply a negative length and a length of `Int.MAX_VALUE` with one byte of data, for both a string and a binary scalar. Direct reads, exact-type scans, layout scans, predicate queries and schema-only reads agree on the exception. Catching the session error and attempting to commit discards the pending write. [Malformed payload tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/BoundedPayloadTest.kt)

**C6 · resolved · Class literals preserve JVM identity across reopen.** Version 2 of the standard `KClass` scalar stores `Class.getName()`, which preserves nested binary names, primitive names and array descriptors, including component type and dimensions. Typed reads resolve primitives explicitly and load other classes without initialization using the class loader captured at registry configuration. Schema-only reads return the exact stored string without resolving the class. [Scalar codec](core/src/main/kotlin/net/codesup/hardgraph/core/store/ServiceBootstrap.kt) · [Schema-only reader](core/src/main/kotlin/net/codesup/hardgraph/core/meta/persistent/StoredPayloadReader.kt)

The reopen regression compares typed results by JVM class identity and structural results by stored name. It covers a nested class, a standard reference type, the eight primitive types and void, and arrays of primitives, references and arrays. [Class literal reopen test](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/ClassLiteralTest.kt)

### Registration interface and pluggable custom types

**R3 · resolved · The owning session controls transaction completion.** The provider-facing `CodecContext` keeps the byte-store session private. Providers can bind slots, store and load nested values, and write counted hard references within the active graph. Partition-context creation is internal. The owning session completes the transaction explicitly or through its JTA resource. [Codec context](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/CodecContext.kt) · [Session completion](core/src/main/kotlin/net/codesup/hardgraph/core/store/ServerSession.kt)

An external provider writes a child and decodes it through a parent’s hard reference. A second transaction sees neither pending record. After reopening, the rolled-back graph is absent and the committed parent resolves to the same child instance as a direct read. A separate API regression checks that the context exposes neither completion methods nor a session handle. The throwing-encoder test continues to cover rollback after a child write. [External provider tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/LayoutProviderTest.kt) · [Failed graph write regression](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/ObjectStoreTransactionTest.kt)

## Review status

All seven findings from the follow-up review have been addressed.

## Previous findings

All fourteen findings from the first review remain resolved. Their original IDs and verification notes follow.

## Metadata model

### M1 · resolved · Property identity survives declared and inherited renames

Each persistent property has a local UUID scoped to the declaring class history. On the declaring class, `property(Account::displayName) { renamedFrom("name") }` carries the predecessor’s ID, storage configuration and wire position into the new revision. Inherited slots reference qualified IDs in wire order. Historical reads use the exact stored field type and the current accessor for that ID. Schema-only reads retain the field names of the recorded revision. [Property builder](core/src/main/kotlin/net/codesup/hardgraph/core/meta/PropertyLayoutBuilder.kt) · [Inherited field resolution](core/src/main/kotlin/net/codesup/hardgraph/core/meta/persistent/InheritedProperties.kt)

A pure rename creates a schema revision that shares the previous wire layout. Once published, the rename hint can be omitted. Reopen tests exercise both old and new subclass records, conflicting hints, and appending a declared field after inherited wire slots. [Wire layout tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/WireLayoutTest.kt)

### M2 · resolved · Schema publication advances a transactional history head

MVStore indexes each class history’s head and maintains a unique class-name lookup. Publication checks the expected predecessor under a transactional row lock. The head, name claim, layout record and pending object writes commit together. Repeating the current revision verifies the immutable record. A competing successor or conflicting initial history aborts publication. The commit path uses indexed lookups in its existing transaction. Full schema inspection still enumerates historical records. [MVStore index](mvstore/src/main/kotlin/net/codesup/hardgraph/mvstore/MVSchemaHeads.kt) · [Commit path](core/src/main/kotlin/net/codesup/hardgraph/core/store/ServerSession.kt)

Two publishers starting from the same predecessor race to commit different successors. After reopening, both index lookups return the winner, and the losing layout and object are absent. A separate test checks that explicit publication uses one transaction and performs no layout scan. [Publication tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/SchemaPublicationTest.kt)

## Storage engine interface

### S1 · resolved · Byte-store callers own separate transactions

`ByteStore` now opens explicit sessions. MVStore and the in-memory fixture both keep record operations, commit and rollback on those sessions. Reading a schema through an existing session leaves its transaction open. The MVStore isolation test verifies that one session can roll back while another still has a pending write, and that the surviving write persists after commit and reopen. [ByteStore](core/src/main/kotlin/net/codesup/hardgraph/core/store/ByteStore.kt) · [MVStore isolation tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/MVStoreByteStoreTest.kt)

### S2 · resolved · Deletion releases hard references transactionally

Each object revision records its outgoing hard-reference occurrences and incoming count. Deleting a revision releases its pin. An unpinned revision with zero incoming references is collected, releasing its children in the same transaction. Repeated deletes and identical inserts preserve counts. Soft references do not retain a revision. The reader distinguishes a missing root from a missing hard-reference target and reports both IDs for a dangling edge. Unreachable cycles still require a separate collection pass. [Collection algorithm](core/src/main/kotlin/net/codesup/hardgraph/core/store/ReferenceGraph.kt) · [MVStore rollback and reopen tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/ReferenceCountingTest.kt)

### S3 · resolved · Session enrollment and store shutdown share one lock

MVStore checks that the store is open, begins the transaction and registers the session under one lifecycle lock. Shutdown marks the store closed and snapshots enrolled sessions under that same lock, then releases it before rolling them back. A concurrent open either enrolls in time for shutdown or receives the closed-store error. [MVStoreByteStore](mvstore/src/main/kotlin/net/codesup/hardgraph/mvstore/MVStoreByteStore.kt)

The regression reproduced a session whose transaction was still open after the database had closed. It races eight session openers with shutdown, verifies that every returned session is already closed, and reopens the file to check that a pending write was rolled back. [Concurrent open and close test](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/MVStoreByteStoreTest.kt)

### S4 · resolved · Byte-store transactions select partitions per operation

`ByteStore.session()` opens one transaction spanning both partitions. Record operations default to objects and accept an explicit metadata partition. The typed `ObjectStore.session(partition)` still uses its argument to select the appropriate codecs. The regression stores distinct payloads under the same revision ID in one commit, rolls back deletions from both partitions, and checks both payloads after reopening. [Byte-store contract](core/src/main/kotlin/net/codesup/hardgraph/core/store/ByteStoreSession.kt) · [MVStore partition test](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/MVStoreByteStoreTest.kt)

### S5 · resolved · Exact-type scans match the full argument tree

`findAll(StoredType)` compares the layout revision and the complete ordered tree of stored type arguments. An empty argument list matches only records with no arguments. `findAllByLayout(layoutId)` selects every instantiation of that exact revision and decodes each record using its own header. Class-based codec scans use this layout-wide path. The reopen test distinguishes two boxes whose arguments differ only in the element type of a nested list. [Byte-store scan contract](core/src/main/kotlin/net/codesup/hardgraph/core/store/ByteStoreSession.kt) · [Regression test](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/GenericObjectStoreTest.kt)

### S6 · resolved · Both backends report collected revision IDs

The byte-store delete contract returns the IDs physically removed, including descendants. MVStore and the memory fixture share the traversal. Sessions use the result to evict collected instances from the read cache. [ByteStoreSession](core/src/main/kotlin/net/codesup/hardgraph/core/store/ByteStoreSession.kt)

## Codec model

### C1 · resolved · Failed graph writes mark the transaction rollback-only

Object and metadata codecs share a rollback-only marker on the byte-store transaction. An exception during record encoding, insertion, or root pinning preserves the first failure. A subsequent commit rolls back the entire transaction, including earlier successful writes. JTA also marks the ambient transaction rollback-only. The regression writes a child from a custom parent encoder, throws, catches the error and attempts to commit. After reopening, both partitions are empty. [Record writer](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/ObjectRecordWriter.kt) · [MVStore regression](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/ObjectStoreTransactionTest.kt) · [JTA regression](jta/src/test/kotlin/net/codesup/hardgraph/jta/JtaByteStoreTest.kt)

### C2 · resolved · Builders can expose an instance for cyclic references

The writer reserves the revision ID before encoding children and batches inserts when it encounters a back-reference. The store inserts the revisions before retaining their hard edges. A builder can expose its final instance before decoding children. Successful graph reads promote their instances to the session cache. Constructor-only builders report the path to a back-reference they cannot construct. Explicit collection of unreachable hard cycles is covered under S8. [Builder contract](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/ObjectBuilder.kt) · [Reopen and failure tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/CyclicObjectGraphTest.kt)

### C3 · resolved · Concurrent sessions share revision IDs for live instances

The standard bootstrap takes the revision ID directly from `RevisionIdentifiable` instances. For `Identifiable` instances it uses the declared history UUID and tracks exact revisions with weak keys compared by JVM reference identity. The same weak table tracks objects that have no declared ID. Lookup, ID generation, explicit assignment and reference-queue cleanup share a per-manager lock. Concurrent implicit lookups of one live instance through the same manager return the same full revision ID. Writes to that revision still follow the storage engine’s transaction conflict rules. Equal but distinct instances without a declared ID receive separate histories. Collected instances release their keys and IDs on the next table access. [ReferenceTableIdentityManager](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/impl/ReferenceTableIdentityManager.kt) · [Identity and cleanup tests](core/src/test/kotlin/net/codesup/hardgraph/core/codecs/ReferenceTableIdentityManagerTest.kt)

The instance-to-ID association is independent of transaction commit. Retrying a rolled-back implicit write with the same live instance reuses its ID. An explicit write still rebinds the instance when the writer assigns the supplied revision, and rollback discards the stored write while preserving that association. [Concurrent session and rollback tests](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/ConcurrentIdentityTest.kt)

### C4 · resolved · Trailing record bytes mark the transaction rollback-only

Direct reads and scans verify that the codec consumed the entire record before assigning the revision ID or retaining the decoded instance. Trailing bytes raise an error with the record ID, layout ID and unread byte count. The transaction retains the first rollback cause. Catching the read error and attempting to commit discards pending writes. [ObjectRecordReader](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/ObjectRecordReader.kt) · [Direct read, query and scan regression tests](core/src/test/kotlin/net/codesup/hardgraph/core/codecs/RecordPayloadValidationTest.kt)

## Registration interface and pluggable custom types

### R1 · resolved · Codec factories declare whether they accept unbound stars

`CodecFactory.acceptsUnboundStarProjections` defaults to false. Simple codec factories opt in, and the override factory forwards its delegate’s policy. When an opted-in codec handles a star-projected type, its binding preserves the original type arguments and passes an empty list of argument delegates. For a reference to a class history, the reader checks the factory selected by the target record’s exact layout revision. The history head’s provider can be absent. [Codec factory contract](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/CodecFactory.kt) · [Decorated codec reopen test](mvstore/src/test/kotlin/net/codesup/hardgraph/mvstore/LayoutProviderTest.kt)

### R2 · resolved · Property storage kinds follow declared type argument paths

The property DSL applies storage kinds to the root or any nested argument by zero-based path. Map keys, map values and custom generic arguments use the same type-reference builder. Restoring a schema preserves these choices. [PropertyLayoutBuilder](core/src/main/kotlin/net/codesup/hardgraph/core/meta/PropertyLayoutBuilder.kt) · [Schema restoration tests](core/src/test/kotlin/net/codesup/hardgraph/core/codecs/MetadataBootstrapTest.kt)
