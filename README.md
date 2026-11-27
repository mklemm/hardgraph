# Hardgraph

Hardgraph is an embedded object store written in Kotlin for the JVM. Applications register reference classes and inline value types, persist object graphs in an H2 MVStore file, and retrieve exact revisions by `VersionId` or the latest revision by history UUID in explicit transactions. The binary codec uses registered class layouts to interpret payloads. The broader design for graph updates, revision history, indexing, and distribution is described in the [English concept](CONCEPT.md) and the [German original](CONCEPT_de.md).

## Modules

| Module | Role |
| --- | --- |
| [`objectio`](objectio/) | Object sessions, class registration and layout metadata, binary codecs, and the `ByteStore` backend interface. |
| [`store`](store/) | File-backed H2 MVStore implementation using `TransactionStore`, with separate maps for object records and metadata. |
| [`hardgraph-jta`](hardgraph-jta/) | One-phase Jakarta Transactions integration. Integration tests exercise transaction-scoped access, including injection into a CDI transactional bean. Two-phase prepare and XA recovery are unavailable. |

## Build and use

The Gradle build targets JDK 25. Run `./gradlew build` to build the library modules or `./gradlew check` to run their checks and tests.

```kotlin
import java.nio.file.Path
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.store.MVStoreByteStore

data class Note(val text: String)

MVStoreByteStore(Path.of("notes.mv")).use { bytes ->
    val store = bytes.objectStore { referenceClass(Note::class) }
    val id = store.session().use { session ->
        session.put(Note("Hello")).also { session.commit() }
    }
    store.session().use { session ->
        check(session.get(id, Note::class).text == "Hello")
    }
}
```

The MVStore page-split target defaults to 16 KiB. To use 4 KiB, open the store with `MVStoreByteStore(path, pageSplitSizeBytes = 4 * 1024)`. The setting applies to page splits during writes. You can reopen the same file with either target. Each open file can retain one additional chunk write buffer with a capacity above 4 MiB and up to 16 MiB for reuse across commits. The adapter uses stock H2 and writes the standard MVStore file format.

By default, each MVStore commit waits for the database file to be forced to storage. Open with `MVStoreByteStore(path, forceOnCommit = false)` to skip that force. A successful commit still writes the transaction and makes it visible to other sessions, but recent acknowledged writes can be lost after an OS crash or power failure. This setting applies to data, schema, and maintenance transactions for that store instance and can be changed on reopen.

Commit and rollback end the session. If graph encoding fails, the transaction becomes rollback-only. Attempting to commit then discards all pending writes, including earlier successful puts, and throws. Closing an open MVStore session rolls back pending writes. The local session API also exposes `find`, `findAll`, `query`, and `delete`.

### Named equality indexes

Register an extractor in the model DSL. Give both its behavior and its key encoding stable provider IDs. Create the index explicitly once, before or after writing objects.

```kotlin
import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.IndexKey

val byWord = ProviderId("note.words", 1u)
val utf8 = ProviderId("utf8", 1u)
val store = bytes.objectStore {
    referenceClass<Note>()
    indexProvider(byWord, Note::class, utf8) { note ->
        note.text.lowercase().split(" ").filter(String::isNotBlank).map(IndexKey::text)
    }
}
store.createIndex("words", byWord)
store.session().use { session ->
    val matches = session.lookupIndex("words", IndexKey.text("hello"))
    val notes = matches.map { session.get(it, Note::class) }
}
```

An index covers every stored object revision in one class layout history, including unpinned revisions and generic instantiations. A provider emits zero or more distinct keys. Equality lookup returns matching exact `VersionId`s in primary-key order, once per revision. Use `IndexKey.text` for UTF-8 or `IndexKey.bytes` for a canonical binary encoding, including a framed composite key. Register the same provider when reopening for writes. Lookups, deletion, and garbage collection use persisted entries and work without the extractor.

For binary extraction, use `binaryIndexProvider(id, type, keyFormat) { input -> ... }`. The input contains the revision ID, exact stored type and layout descriptor, outgoing hard-reference IDs, and a bounded payload reader. Both provider forms must reproduce the same keys on live writes and rebuilds. Use revision-local persisted fields, inline values, or reference IDs. Following soft references, reading transient JVM properties, or depending on mutable external state breaks that contract. Bump the extractor version when key selection changes.

Index entries commit and roll back with object writes, cascaded deletions and collection. A low-level insert of a new indexed revision must supply a key set for each applicable `IndexDefinition` from `ByteStoreSession.indexes()`, including an empty set when appropriate. Missing or outdated definitions reject the insert. Ordinary predicate queries continue to scan.

Call `store.rebuildIndex("words")` to recompute the persisted definition, pass a replacement provider ID to change versions, or call `store.dropIndex("words")` to remove it. Call these operations outside an open session or ambient JTA transaction. MVStore serves the old index during rebuild backfill and catch-up. It drains sessions to start change capture and again to publish the replacement. Creation and drop use exclusive access. Reopening after an interruption keeps the last published index.

### Revisions and references

Each revision has a UUIDv7. To append to an existing history, use `val updatedId = session.put(id.next(), updatedValue)`. Keep the returned ID for subsequent exact reads. Each call to `next()` allocates a fresh revision. Read a particular revision with `get` or the highest visible revision with `getLatest(id.objectId, Note::class)`.

Reference properties are hard by default. To make a property follow the latest available revision, call `softReference()` in its `property(...)` block when configuring the class registry. A soft reference is resolved when its containing object is first read in a session. Opening a fresh session resolves it again. Direct `getLatest` calls check the latest visible revision each time.

Inside `property(...)`, use `kind(TypeKind.ValueType)` for the property itself or pass zero-based type argument indices to select a nested type. For a `Map<K, List<V>>`, `kind(TypeKind.ReferenceType, 0)` selects `K` and `kind(TypeKind.SoftReferenceType, 1, 0)` selects `V`. Custom generic types use the same declaration-order paths.

The same edge builder is available inside `property(...) { type { ... } }` and `contentSlot(index) { ... }`. Content slot indices count leaves in depth-first wire order. For example, a codec for `Rows<T>` can describe a repeated group with two slots bound to parameter zero. Its registration can then select different reference policies for those slots:

```kotlin
referenceClass<Rows<*>> {
    providers(rowsCodec, rowsBuilder)
    contentSlot(0) { hardReference() }
    contentSlot(1) { softReference() }
}
```

Use `argument(index) { ... }` to refine nested generic arguments, `target<MyType>()` to select a concrete wire type, and `nullable(false)` to require a value. The property retains its reflected Kotlin declaration in the schema.

Cyclic references can be read when the builder for a back-reference target exposes its final instance through `ObjectBuilder.instanceUnderConstruction`. A setter-based builder can allocate the instance in `beginObject`, populate it in `accept`, and return it from `build`. Custom builder-driven codecs should call `context.beginObject(id, builder, input)` before reading children. The standard property and content codecs do this automatically. Constructor-only builders report the revision path if construction requires an unfinished instance. A cycle requires at least one reference edge.

For mutable model classes, select a built-in construction strategy per layout:

```kotlin
referenceClass<Node> { builderProvider(PropertySetterObjectBuilderStrategy.providerId) }
referenceClass<FieldNode> { builderProvider(JavaFieldObjectBuilderStrategy.providerId) }
```

The setter strategy reads public getters and invokes public setters, including computed properties. The field strategy reads and writes writable JVM backing fields directly, including private fields accessible through reflection. It skips final, static, synthetic and delegated fields. Both builders create a fresh instance using an accessible no-argument or all-optional constructor and can restore back-references to it. Their provider IDs are available automatically at reopen. For a hierarchy, select the strategy on the classes declaring the persistent properties or set the registry default with `objectBuilderStrategy(...)`.

Each `put` records a snapshot. Mutating the in-memory instance after writing it leaves the stored revision intact. To persist the updated state in the same history, call `put(previousId.next(), value)`.

Explicit `put` calls pin the stored revision by default. Use `topLevel = false` to write without adding a pin. Nodes written while traversing references start unpinned. `pin(id)` and `unpin(id)` change an existing revision's root status transactionally and report whether it changed. `isPinned(id)` reads that status. Unpinning only changes the root flag. Deleting a revision releases its pin and collects it when its incoming hard-reference count is zero. Collection releases its outgoing references in the same transaction. Shared and pinned children survive. Soft references do not retain a revision. Custom codecs writing an exact reference directly should use `CodecContext.writeHardReference`. Codecs using a hard-reference type slot already register the edge.

Call `objectStore.collectGarbage()` for an explicit sweep. It returns the number of object revisions reclaimed after commit. The collector follows hard references from pinned revisions and removes every unreachable revision, including cycles and standalone objects written with `topLevel = false`. To retain a staged object across a sweep, pin it or attach it to a pinned graph before committing. Published metadata stays available. Run collection outside any session or ambient JTA transaction you own. It waits for open sessions to finish, queues new sessions, and holds exclusive access through commit.

Both MVStore partitions use 32-byte keys consisting of the 16-byte history UUID followed by the 16-byte revision UUIDv7 in network byte order. The highest unsigned bytewise key in a history determines its latest visible revision. Hard references store both UUIDs and soft references store only the history UUID. Use a fresh store with this development format.

### Renaming a persistent property

Declare the previous name on the class that owns the property. For example, to rename `Account.name` to `displayName`:

```kotlin
referenceClass<Account> {
    property(Account::displayName) { renamedFrom("name") }
}
```

Publish the revised schema or commit a record that uses it. Subsequent openings can omit the hint. Subclasses inherit the same property ID, and old records bind to the current accessor. Schema-only inspection reports the name used by each revision. A rename preserves the field’s wire position.

### Publishing a model before writing objects

Call `publishSchema()` on the configured object store to commit all explicitly registered write layouts and their dependencies, including classes with no stored instances.

```kotlin
val objects = bytes.objectStore {
    referenceClass<Receipt>()
    valueClass<PaymentStatus>()
}
objects.publishSchema()
val schema = bytes.readSchema()
```

Publication runs in its own transaction. A transactional index compares each class history’s head with the expected predecessor. A competing successor rolls back the publication and its pending writes. An `ObjectStore` remembers exact layout revisions after their publishing transaction commits. In automatic mode, later sessions still traverse layout dependencies and check the indexed head before reusing a remembered revision. A rolled-back publication can be retried. Historical replacement classes serve as read bindings, and the standard value-type bootstrap supplies its collection, array and scalar layouts. By default, opening the store only configures the registry, and writing objects persists the layouts they use.

To require separate schema publication, pass `SchemaPublicationMode.Explicit` to `objectStore`. Register application-defined concrete runtime types that can occur in the graph. The standard bootstrap already supplies collection implementations such as `ArrayList`.

```kotlin
val objects = bytes.objectStore(SchemaPublicationMode.Explicit) {
    referenceClass<ReceiptBatch>()
}
objects.publishSchema()
objects.session().use { session ->
    session.put(batch)
    session.commit()
}
```

In this mode, `put()` rejects an unpublished layout anywhere in the graph and marks the transaction rollback-only. Creating an index also requires its target schema to be published. On reopen, matching published layouts are available immediately. Each writer checks the current heads of the layouts it used and their dependencies before commit, including dependencies of nullable fields whose values were absent. An unrelated schema change can proceed independently.

### Inspecting and binding a stored schema

The stored schema, layout descriptors, and wire-format types live in `net.codesup.hardgraph.objectio.meta.persistent`.

```kotlin
val schema = bytes.readSchema()
val head = schema.latest("example.Receipt")
val revisions = head?.let { schema.history(it.id.objectId) }
val descriptor = schema.layout(layoutVersionId)
val fields = schema.readPayload(bytes.load(receiptId)) // import net.codesup.hardgraph.objectio.meta.persistent.readPayload

val reader = bytes.objectStore(schema)
val writer = bytes.objectStore(schema) { referenceClass<Receipt>() }
```

The snapshot contains committed layout descriptors, including field order, type references and history links. It can be inspected after closing the store and requires only Hardgraph's metadata reader. Pass a snapshot from the same store to `objectStore(schema)` to bind ordinary domain classes on demand as records are read. A missing JVM binding is reported when needed. Configure custom decoders or historical aliases in the binding block. Explicit write registrations and their dependencies derive candidate layouts from current classes. The existing `objectStore { ... }` convenience also discovers available stored classes for writing.

Each layout revision records its payload encoding and inline type tag. The structural reader returns ordered property maps, sequence lists, lists of map-entry pairs in wire order, and enum names. Hard and soft references yield a `VersionId` and a history UUID respectively. A polymorphic inline value carries its runtime layout ID. A different runtime layout also carries its resolved type arguments, so the reader can handle reordered generic parameters without inspecting a JVM superclass.

Object headers identify the exact schema revision used to write each record. Each revision also stores a `wireLayoutId`, the ID of the revision in its history that introduced its current wire layout. Use `schema.wireLayout(schemaId)` to inspect physical slots in stream order. Consecutive revisions can share this layout across changes to declaration metadata or builder providers. An inline field depends on its target’s wire format. Hard and soft reference declarations identify the target class history by UUID. A new target revision leaves the referring schema revision and its wire layout reusable. Each referenced record supplies its exact schema revision at read time. Inline declarations and supertype edges retain exact revision IDs.

Typed reads bind the exact schema revision to a JVM class and builder. For ordered properties, an object-builder factory can implement `validateReadBinding` to check the actual JVM properties, including inherited fields, before constructing an instance. A setter-based builder can require writable properties here. Schema inspection and structural reads work independently of those binding requirements.

Enum layouts store the allowed names in sorted order. Enum payloads use a length-prefixed UTF-8 name. Adding or removing a symbol changes the layout revision. Custom scalar codecs can declare `formatId` and `formatVersion` in `simpleValueClasses`. The defaults are the JVM binary name and version one. Choose a distinct ID when replacing an existing format, and increment its version when the byte representation changes. For raw class-level encoder or decoder overrides, declare `codecFormat("example.money", 1u)`. The structural reader includes Hardgraph’s standard scalar codecs and accepts application readers keyed by the exact format ID and version.

Each `ClassLayout` and stored layout revision exposes its declared `typeParameters` in declaration order. Each declaration contains its name, variance, and upper bounds. Bounds preserve nested type arguments, use-site projections, stars, and nullability. Property types and recursive bounds such as `T : Comparable<T>` refer to a parameter by index. Use `slot.resolve(layout.typeParameters)` with the layout revision that owns the reference.

The builder automatically registers non-primitive classes named in bounds, including classes used only inside nested arguments. Explicit schema publication and ordinary object writes persist these dependencies. Register concrete polymorphic subtypes separately unless they already appear as concrete types elsewhere in the model.

Each selected property records its declaration visibility (`visibility`, nullable when Kotlin reflection cannot represent it) and whether it is a `var` (`isVar`). A public `var` with a private setter retains public property visibility. Each stored property exposes its Kotlin type through `declaredType`, including nested invariant, `in`, `out`, and star projections and nullability. At each mapped Kotlin collection interface, `kotlinCollectionClassifier` records the qualified read-only or mutable name. The shared JVM layout and `type` field still describe the codec binding. An `in T` argument gives no concrete readable element type, so its codec slot is a star. Schema publication supports that declaration; writing a value that needs the unknown element codec requires a suitable custom codec.

Each revision records its declaration kind in `classKind` and its final, open, abstract, or sealed status in `modality`. Use `schema.superclassOf(layout)` and `schema.interfacesOf(layout)` to distinguish direct parent edges and retain their generic arguments without loading domain classes.

Each layout references the exact revisions of its direct superclass and interfaces, including nested generic arguments. The builder registers ancestors automatically. Each ordered-property layout stores its own selected declared properties and the names of inherited properties selected by its builder. Configure inherited fields on their declaring class. Typed and structural readers consume local fields first, then resolve inherited declarations from the nearest ancestors. An override or a shared interface contributes a selected field once. A change to a referenced ancestor layout advances dependent layouts and leaves older records readable through their original hierarchy. Scalar and collection payloads retain their own wire encodings.

### Restoring custom providers

A layout can identify its codec factory, object-builder factory, and identity manager independently. Each `ProviderId` consists of a stable application name and an unsigned contract version. Register a provider in the registry DSL, then select its ID on the write layout. Selection is persisted by ordinary writes or by `publishSchema()`.

```kotlin
val invoiceBuilder = ProviderId("billing.invoice-builder", 1u)
val writer = bytes.objectStore {
    builderProvider(invoiceBuilder, Invoice::class) { type -> InvoiceBuilderFactory(type, services) }
    referenceClass<Invoice> { builderProvider(invoiceBuilder) }
}
writer.publishSchema()

val reader = bytes.objectStore(bytes.readSchema()) {
    builderProvider(invoiceBuilder, Invoice::class) { type -> InvoiceBuilderFactory(type, services) }
}
```

The provider lambda may return an existing instance or construct one with application dependencies. For direct registration through `setCodecFactory`, `setObjectBuilderFactory`, or `identityManager`, supply a component with a `providerId` to register and select it in one call. A null component ID uses the locally configured default contract; select an explicit ID whenever reconstruction depends on custom behavior. Provider IDs are unique within each role. A different implementation may serve an existing ID when it honors that contract. Use another version or ID for incompatible behavior or configuration.

For historical scalar encodings use `simpleCodecProviders { ... }`; multiple wire-format versions can target the same JVM class. For a raw class-level codec use `rawCodecProvider(id, type, encoder = ..., decoder = ...)`. The typed reader selects providers using the object's exact layout revision and the JVM class selected by any `historicName` binding. Register a polymorphic strategy when one ID serves several target classes. Schema inspection requires only the built-in metadata reader. For class-free inspection of an application-specific wire format, pass its structural decoder to `readPayload`.

### Reading historical classes

Register a compatibility class by the stored JVM binary name and, for a multi-version layout history, an inclusive range of zero-based positions along the stored predecessor chain, oldest first.

```kotlin
val objects = bytes.objectStore {
    referenceClass<OldReceipt> { historicName("example.Receipt", versions = 0u..2u) }
    referenceClass<Receipt>()
}
```

Use `session.get(oldId, OldReceipt::class)` to read the old revision, then `session.put(oldId.next(), migratedReceipt)` to write the converted value in the same object history. The compatibility registration is read-only. Stored fields are read in their historical order and matched by name. The ordinary constructor builder accepts additional optional parameters. Supply the original decoder for custom wire encodings. Omit `versions` for a single-layout history. If the original JVM class is unavailable, register a binding for each revision the application needs to materialize.

## Implementation delta

| Concept | Implemented today | Remaining scope |
| --- | --- | --- |
| Storage and transactions (§§3, 16) | `ByteStore` and `ByteStoreSession` abstract version-keyed reads, writes, deletes, scans, commit, and rollback. MVStore commits object records and class metadata together. Tests cover reopen, rollback, overlapping sessions, and cleanup of unfinished transactions. | Sorted range and batch APIs, an explicit snapshot API, and a documented object-level isolation contract. MVStore is the sole production backend. |
| Entities, values, and immutable objects (§4) | `referenceClass` and `valueClass` set reference or inline encoding. Property and generic-argument overrides are available. The default builder reconstructs immutable Kotlin objects through their primary constructors. | General support for immutable Java domain classes. The extension points allow custom codecs and builders, and built-in codecs cover selected Java types. |
| UUID identity and graph updates (§§4–6) | Default identity managers keep per-layout instance-to-version maps using reference equality and generate random history UUIDs. Hard references encode the exact version, and soft references encode the history UUID and resolve the latest visible revision. Reads of the same version within a session reuse its decoded instance. Builders with early instances support cycles through references. | Automatic identity transfer to immutable copies, matching original and replacement graph nodes, a graph-update API, and compact internal reference IDs. |
| Binary format (§7) | Layout-ordered payloads omit property names. The codecs support signed and unsigned fixed-width integers, floating point, length-prefixed UTF-8 strings, nullable markers, arrays, collections, maps, and custom types. Final inline types omit runtime tags, polymorphic inline values carry a layout version ID, and stored references resolve their type from the target record. Each MVStore record has a header containing a format marker, layout version ID, and any generic type metadata. | Schema-selected UTF-16 or UTF-32, the illustrated null bitmap and variable-width integer encoding, and canonical encoding rules for unordered collections, Unicode normalization, and floating-point edge cases. |
| Schema registry and evolution (§8) | Class layout metadata persists separately from object payloads. Stored layouts describe payload encoding, inline tagging, enum symbols, and ordered fields with nullability, storage kind, and generic arguments. Versions increment under the same layout history UUID and link to predecessors. Tests read records written with different compatible layout versions after reopening the store. Custom runtime provider contracts can be restored by role and exact version. | Stable property IDs, and general schema migrations. Historical decoding still resolves stored property names against the registered JVM class and uses the current construction machinery. |
| Functional secondary indexes (§9) | Named non-unique equality indexes, typed and binary provider bindings, exact revision lookup, transactional maintenance, online rebuild and exclusive drop. | Online creation, range queries, and automatic query planning. |
| Structural optimistic concurrency (§§10, 16) | MVStore provides storage transactions. `ServerSession` checks for conflicting class layout versions at commit. | Entity base revisions, structural stale-write detection, atomic validation of entity revisions, ABA detection, and three-way property merges. The layout check applies to schema metadata. |
| ChangeSets, revisions, and content hashing (§§5, 11, 15) | Multiple revisions can coexist under one history UUID. Applications write a chosen revision with `put(versionId, value)`. | Automatic revision assignment for updates, unchanged-state detection, content hashes, property ChangeSets, commit IDs, and a transactional change log. |
| Enhancement and lazy loading (§§12–13) | Registry configuration and reflection handle the default object construction and identity binding. References resolve during decoding. | A bytecode enhancer or compiler plugin, instrumented identity or base-revision fields, transparent lazy references, prefetch, and batch resolution. |
| Distribution and caching (§14) | UUID references can represent identity independently of a JVM instance. The decoder reuses objects for the lifetime of a session. | Cross-process object transfer, replication protocols and replay, node authority and sharding, cache tiers and invalidation, offline sync, and multi-writer or distributed transactions. |
| Benchmarks (§18) | The repository has correctness and integration tests. | A reproducible benchmark suite for storage, serialization, transaction sizes, and concurrent workloads. |

## Development phases

- **Phase 1 is substantially implemented.** The local core has UUIDs, persisted layouts, binary codecs, reference and value types, an identity map, and explicit MVStore transactions. The phase still calls for automatic identity-preserving graph updates.
- **Phase 2 has some building blocks.** Collection codecs and shared-reference decoding work. Immutable graph reconciliation, structural comparison, ChangeSets, and object-level optimistic concurrency remain open.
- **Phase 3 supports named equality indexes.** Phases 4–6 cover enhancement, replication and caching, and advanced distribution.

This assessment is based on the production code and existing tests. `./gradlew --offline check` passed across all three modules. The test suite validates current behavior, including reopening stores with historical layouts and committing or rolling back through JTA. No performance measurements were run.
