# Hardgraph architecture review

**Overall rating: 6/10, slightly above average for an early-stage persistence library.** This is an engineering judgment from a source review, not a measured industry percentile. On this scale, 5 means a coherent prototype whose guarantees still depend on caller discipline. An 8 would require transaction isolation, graph integrity and provider substitution to hold across implementations and failure paths. Against that production standard, Hardgraph falls short.

The strongest decision is the split between the exact schema revision stored on each record, the wire layout used to interpret its bytes, and the runtime binding used to build an instance. A declaration can evolve without necessarily changing the decoder. Recursive content descriptors and versioned provider IDs also solve a real extension problem. External-provider reopen tests exercise the boundary from a consumer’s perspective. These choices put the model ahead of the operational guarantees underneath it. [Wire-layout tests](store/src/test/kotlin/net/codesup/hardgraph/store/WireLayoutTest.kt) · [External generic provider tests](store/src/test/kotlin/net/codesup/hardgraph/store/SeriesProviderTest.kt) · [Recursive content tests](store/src/test/kotlin/net/codesup/hardgraph/store/RecursiveContentTest.kt)

**Scope and severity.** This review follows schema publication, object reads and writes, MVStore transactions, and custom provider binding in the working tree. The findings describe source-level behavior. The concurrency examples are failure scenarios inferred from the code. **severe** means a public path can compromise identity, stored graph integrity or transaction ownership. **medium** means a supported use case has a material correctness, scalability or extensibility limit. **minor** means a narrower contract discrepancy with a localized fix. Intentionally excluding properties the builder considers irrelevant and requiring executable providers at boot are design choices. [Project concept](CONCEPT.md)

## Metadata model

### M1 · medium · A property rename loses its persistent identity

A stored field has a name and type information, but no stable field ID. Inherited field selection also carries property names. An old revision still describes its own bytes, but the schema gives a historical binder no way to tell a rename from removing one property and adding another of the same type. This is the evolution case anticipated in §8.3 of the concept. [StoredPropertyLayout](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/StoredPropertyLayout.kt) · [StoredClassLayoutStructure](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/StoredClassLayoutStructure.kt)

**Proposal.** Identify a field by its declaring class history and a stable local ID. Keep its revision-specific name for reflection and inspection. Let the DSL associate a renamed property with its existing ID. Verify a rename in a base class by reopening old and new subclass records and checking that the field binds correctly in both.

### M2 · medium · Checking a schema head reloads the entire schema history

When a commit has pending schema revisions, it takes a monitor on the byte store, opens another session and materializes every stored class layout to check the head for each affected name. An unrelated class with a long history therefore increases publication cost while other session commits wait. The head check and publication also rely on all writers sharing that JVM monitor. [RegistryMetadata](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/RegistryMetadata.kt) · [ServerSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt)

**Proposal.** Maintain a transactional head index keyed by class history, with a name lookup for bootstrap. Compare each affected head against the expected parent and advance it in the same transaction as the new revisions. Keep full-history enumeration for inspection. Verify that two publishers racing from one parent cannot both advance the head.

## Storage engine interface

### S1 · severe · Direct byte-store callers share a transaction

`ByteStore` extends `ByteStoreSession`. MVStore implements the inherited operations through one default session. Caller A can insert a record and caller B can commit or roll it back. Locking individual methods cannot establish ownership across those calls. Explicitly opened sessions already provide the right isolation boundary. [ByteStore](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStore.kt) · [MVStoreByteStore](store/src/main/kotlin/net/codesup/hardgraph/store/MVStoreByteStore.kt)

**Proposal.** Make the store a session factory and give commit and rollback exclusively to the session owner. A convenience transaction block can open and finish its own session. Verify that B’s rollback cannot discard A’s pending insert.

### S2 · severe · Deletion can break a retained graph and hide the cause

`ServerSession.delete` removes the target revision without checking incoming hard references. After deleting a child and reopening, its parent row still exists, but `find(parent)` can return null because it catches a missing-record exception from anywhere in decoding. Pinning the parent does not protect its child. This is an integrity issue even before automatic garbage collection is introduced. [ServerSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt) · [ObjectRecordReader](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordReader.kt)

**Proposal.** Record outgoing hard edges alongside their source in the same transaction, including edges emitted by custom codecs. Reject removal while a retained source points to the revision. Make only an absent root lookup produce null and report a dangling child with both IDs. Test two pinned parents sharing one child across deletion and reopen. Define soft-history retention independently before enabling collection.

### S3 · severe · Opening a session races with closing the store

Session creation checks the closed flag, begins a transaction and adds to a mutable set outside the lock used for removal and shutdown. Shutdown can snapshot the set between those steps and close the underlying store while a new session is being enrolled. Concurrent opens also mutate the same set without coordination. [MVStoreByteStore](store/src/main/kotlin/net/codesup/hardgraph/store/MVStoreByteStore.kt)

**Proposal.** Guard the state transition and session enrollment with one lifecycle lock. Mark the store closing and take the session snapshot under that lock, then close the sessions outside it. Exercise concurrent opens and shutdown with a barrier and assert that each open either fails cleanly or yields a tracked session.

### S4 · medium · Selecting a partition at session creation has no effect

Both MVStore and the in-memory fixture ignore the partition supplied to `session(partition)`. A caller opening `session(Meta)` and then calling `load(id)` reads the objects partition. The metadata bootstrap works because it passes its partition again on operations. [ByteStoreSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ByteStoreSession.kt) · [MVStoreByteStore](store/src/main/kotlin/net/codesup/hardgraph/store/MVStoreByteStore.kt) · [MemoryStore](objectio/src/testFixtures/kotlin/net/codesup/hardgraph/objectio/codecs/MemoryStore.kt)

**Proposal.** Remove the misleading session argument and retain explicit per-operation partitions so object and schema writes can share one transaction. Test the same key in both partitions using the public byte-store API.

### S5 · medium · Typed scans silently ignore generic arguments

`findAll(StoredType)` passes the requested type to the backend, where both implementations compare only the layout revision ID. A query specifying `Series<Int, Unit>` can therefore return records written with another first argument. A raw-class scan is useful too, but callers currently cannot express the distinction reliably. [ObjectRecordReader](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordReader.kt) · [MVSession](store/src/main/kotlin/net/codesup/hardgraph/store/MVSession.kt) · [MemoryStore](objectio/src/testFixtures/kotlin/net/codesup/hardgraph/objectio/codecs/MemoryStore.kt)

**Proposal.** Expose separate exact-type and layout-wide scan operations. Compare the entire stored type for the former and route class-only queries through the latter. Test both against two instantiations of one generic class.

### S6 · minor · The test backend and MVStore disagree on deletion results

MVStore returns the encoded record envelope from `delete`. The in-memory fixture returns only payload bytes. Code consuming the result can pass fixture tests and misinterpret production bytes. [MVSession](store/src/main/kotlin/net/codesup/hardgraph/store/MVSession.kt) · [MemoryStore](objectio/src/testFixtures/kotlin/net/codesup/hardgraph/objectio/codecs/MemoryStore.kt)

**Proposal.** Return a Boolean if callers only need existence, or a decoded `StoredObject?` if they need the removed record. Use one contract test against both backends for existing and absent keys.

## Codec model

### C1 · severe · An encoding failure can leave a partial graph eligible for commit

Encoding a parent can insert referenced children before the parent’s immutable-version conflict check runs. If that check fails, or a custom encoder throws after writing a child, the session can still commit those child rows and their pending metadata. This requires the caller to catch the failure and subsequently commit. [ObjectRecordWriter](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/codecs/ObjectRecordWriter.kt) · [ServerSession](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/store/ServerSession.kt)

**Proposal.** Mark the session rollback-only after a potentially mutating encode fails. If continuing the transaction after a failed put is a requirement, use an operation savepoint covering rows, pins and pending schema state. Verify by throwing after the first child, attempting to commit and reopening the store.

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

### R2 · medium · The element-kind DSL assumes payload position from the JVM class

`elementTypeKind` accepts a content payload, then overrides type argument 0, or 1 for a JVM map. Recursive content permits a custom type such as `Rows<Tag, T>` whose repeated slot is bound to argument 1. The convenience setter would target `Tag` or reject the configuration when the kind is incompatible. The underlying DSL already supports explicit argument paths. [PropertyLayoutBuilder](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/PropertyLayoutBuilder.kt) · [PayloadEncoding](objectio/src/main/kotlin/net/codesup/hardgraph/objectio/meta/persistent/PayloadEncoding.kt)

**Proposal.** Resolve the convenience setter from an unambiguous repeated-slot descriptor. For groups with multiple candidate slots, require the existing explicit argument path or a named slot. Verify a repeated second parameter and a grouped payload with two independently configurable slots.

## Suggested order of work

1. Establish transaction ownership, synchronized session enrollment and failure atomicity (S1, S3, C1). These changes provide the transaction boundary needed to maintain reference edges.
2. Protect existing references on delete and make identity assignment safe across sessions (S2, C3). These directly affect whether a retained graph can be reopened with its intended identity.
3. Settle field identity and the provider binding contracts (M1, R1, R2) before more schemas and external providers rely on the current conventions. The remaining findings can be addressed independently.
