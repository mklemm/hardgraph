# Hardgraph architecture review

**Overall rating: 6/10, slightly above average for an early-stage persistence library.** This is an engineering judgment from a source review, not a measured industry percentile. On this scale, 5 means a coherent prototype whose guarantees still depend on caller discipline. An 8 would require transaction isolation, graph integrity and provider substitution to hold across implementations and failure paths. Against that production standard, Hardgraph falls short.

The strongest decision is the split between the exact schema revision stored on each record, the wire layout used to interpret its bytes, and the runtime binding used to build an instance. A declaration can evolve without necessarily changing the decoder. Recursive content descriptors and versioned provider IDs also solve a real extension problem. External-provider reopen tests exercise the boundary from a consumer’s perspective. These choices put the model ahead of the operational guarantees underneath it. [Wire-layout tests](store/src/test/kotlin/net/codesup/hardgraph/store/WireLayoutTest.kt) · [External generic provider tests](store/src/test/kotlin/net/codesup/hardgraph/store/SeriesProviderTest.kt) · [Recursive content tests](store/src/test/kotlin/net/codesup/hardgraph/store/RecursiveContentTest.kt)

**Scope and severity.** This review follows schema publication, object reads and writes, MVStore transactions, and custom provider binding in the working tree. The findings describe source-level behavior. Concurrency findings distinguish reproduced failures from scenarios inferred from the code. **severe** means a public path can compromise identity, stored graph integrity or transaction ownership. **medium** means a supported use case has a material correctness, scalability or extensibility limit. **minor** means a narrower contract discrepancy with a localized fix. Intentionally excluding properties the builder considers irrelevant and requiring executable providers at boot are design choices. [Project concept](CONCEPT.md)

## Metadata model

### M1 · medium · A property rename loses its persistent identity

A stored field has a name and type information, but no stable field ID. Inherited field selection also carries property names. An old revision still describes its own bytes, but the schema gives a historical binder no way to tell a rename from removing one property and adding another of the same type. This is the evolution case anticipated in §8.3 of the concept. [StoredPropertyLayout](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/StoredPropertyLayout.kt) · [StoredClassLayoutStructure](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/StoredClassLayoutStructure.kt)

**Proposal.** Identify a field by its declaring class history and a stable local ID. Keep its revision-specific name for reflection and inspection. Let the DSL associate a renamed property with its existing ID. Verify a rename in a base class by reopening old and new subclass records and checking that the field binds correctly in both.

### M2 · medium · Checking a schema head reloads the entire schema history

When a commit has pending schema revisions, it takes a monitor on the byte store, opens another session and materializes every stored class layout to check the head for each affected name. An unrelated class with a long history therefore increases publication cost while other session commits wait. The head check and publication also rely on all writers sharing that JVM monitor. [RegistryMetadata](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/RegistryMetadata.kt) · [ServerSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt)

**Proposal.** Maintain a transactional head index keyed by class history, with a name lookup for bootstrap. Compare each affected head against the expected parent and advance it in the same transaction as the new revisions. Keep full-history enumeration for inspection. Verify that two publishers racing from one parent cannot both advance the head.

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

### C2 · medium · Graph traversal has no construction protocol for cycles

The writer records an instance as written after encoding it. A new A → B → A graph can re-enter A before its row exists and recurse until stack exhaustion. On read, the cache explicitly rejects an in-progress ID. Shared nodes in an acyclic graph work, but the cycle support described in the concept needs a distinct builder capability. [ObjectRecordWriter](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordWriter.kt) · [SessionReadCache](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/SessionReadCache.kt) · [Concept](CONCEPT.md)

**Proposal.** Reserve IDs and bindings before traversing edges. Allow builders that support cycles to allocate a shell before filling it, or supply an explicit deferred-reference mechanism. Reject unsupported immutable construction cycles with a diagnostic naming the path. Test self-reference, a two-node cycle and an acyclic shared child.

### C3 · severe · The default identity manager outlives sessions and races on assignment

The layout’s default reference table holds strong references to instances in an unsynchronized identity map. Closing a session clears its read cache, but a long-lived registry still retains instances assigned through this manager. Concurrent sessions obtaining an ID for the same instance can also assign different histories. [ReferenceTableIdentityManager](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/impl/ReferenceTableIdentityManager.kt) · [ClassLayout](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/ClassLayout.kt) · [ServerSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt)

**Proposal.** Preserve cross-session identity for live instances with a weak, reference-identity keyed table, queue-based cleanup and atomic lookup-or-create. Test concurrent lookup on one instance and distinct IDs for two equal instances. A conventional equality-keyed weak map would merge the latter.

### C4 · medium · Runtime decoding accepts unread payload bytes

The schema-only reader checks that it consumed the record. The object reader assigns the revision ID as soon as the codec returns. A mismatched custom codec that reads only a prefix can consequently produce a cached object even though structural inspection rejects the same bytes. [ObjectRecordReader](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordReader.kt) · [StoredPayloadReader](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/StoredPayloadReader.kt)

**Proposal.** Check full consumption at the record boundary before assigning identity or populating the cache, for both direct and scanned reads. Test with a provider that deliberately leaves the last byte unread.

## Registration interface and pluggable custom types

### R1 · medium · Star-projection handling depends on a concrete adapter

Runtime-versus-declared type selection already delegates to the codec factory. A different decision still inspects the implementation: direct binding allows unbound stars for `SimpleCodecAdapter`, while deferred historical binding infers the behavior from an opaque payload descriptor. A decorator forwarding all codec operations can lose the direct-binding behavior solely because its concrete class differs. [CodecArgumentResolver](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/CodecArgumentResolver.kt)

**Proposal.** Make the requirement for bound arguments an explicit codec or format capability. Use the same rule during direct and historical binding without instantiating an unavailable head provider. Verify a decorated opaque codec for a star-projected property on write and after reopen.

### R2 · resolved · Property storage kinds follow declared type argument paths

The property DSL applies storage kinds to the root or any nested argument by zero-based path. Map keys, map values and custom generic arguments use the same type-reference builder. Restoring a schema preserves these choices. [PropertyLayoutBuilder](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/PropertyLayoutBuilder.kt) · [Schema restoration tests](objectio/src/test/kotlin/net/codesup/hardgraph/objectio/codecs/MetadataBootstrapTest.kt)

## Suggested order of work

1. Make identity assignment safe across sessions (C3) so concurrent writers agree on the history of a shared instance.
2. Settle field identity and the provider binding contracts (M1, R1) before more schemas and external providers rely on the current conventions. The remaining findings can be addressed independently.
