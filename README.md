# Hardgraph

A schema-aware, versioned object graph database for the JVM. Native persistence of typed domain objects, explicit reference semantics, compact binary storage and enterprise-grade transaction integration.

## Motivation
Why should anyone need another NoSQL database system?

Most existing NoSQL databases are pure key-value stores with few
relations to object orientedness.
In most cases, they support storing an entire serialized object graph,
but this will end up in a blob, which causes all objects to lose their identity. There won't be a way to query them individually, nor will nodes in the graph be able to evolve independently.

Hardgraph changes that by storing and versioning the edges of the graph as well as the nodes. References are preserved,
object identity is tracked beyond the store, instances can be shared, and deletion keeps track of object usage by reference
counting and garbage collection.

Mapping an object model to a persistent data store has always been challenging.
Solutions like ORM have emerged, but they always needed lots of metadata being supplied,
and there was the "impedance mismatch" between the way programmers
work with objects and databases deal with table-oriented data.

Hardgraph is another approach to this challenge. It combines what users would expect from a database - transactions, indexes, queries
with the way objects are treated in memory: References, object identity and lifecycle, value types, model evolution etc.
Plus, it is targeted specifically at areas where ORM is outdated: Hardgraphs default programming
model matches the way, classes and objects are used in Kotlin: It is based on immutable classes with
an initializing primary constructor, it supports an append-only approach to data management with versioning both
the schema and live data, it respects nullability, and it tries to minimize the amount of user-supplied metadata, for which it
provides a builder DSL rather than annotations or mapping files.

As a recent feature, lazy loading of references has been introduced. Because we want this to be working transparently in the background,
a byte-code enhancement step has been integrated which poses some constraints on your class model. These constraints, and the features of the implementation are outlined in LAZY-LOADING.md

## Basic Concepts

### Object Identity
Objects in JVM memory are by default identified by their memory address. When sending an object to persistent storage, this address
is lost, it has to be translated into another identity feature that exists in the persistent storage.

Hardgraph by default translates the JVM's object identity into a UUID and keeps track of the relationship between this UUID
and the JVM memory reference for as long as the object is in a managed transaction. Strategies for identity tracking
are pluggable and can be specified on a per-class-basis when a Hardgraph store is opened. One other strategy that is
already implemented, uses an explicitly defined "id" property in the managed classes. For this to work, classes must
implement the `Identifiable` interface with a stable UUID. The session assigns a revision when you call `put(value)` on an `Identifiable` or pass a UUID to `put(id, value)`.

This all makes sure that objects that an object graph stays in its original form when it is restored from the database,
and that objects are written to the store only once, no matter where and how often they appear in the object graph.

### Schema-awareness
Hardgraph deliberately depends on a defined schema to be able to encode and decode stored objects. It doesn't allow to decode a
stored object graph into an unknown class model, like e.g. the good old Java serialization does. This outdated behavior
has been the source of security vulnerabilities and other headaches in the past.

However, depending on a defined schema doesn't mean that you have to define the schema manually in parallel to your class definitions.
Most of the schema is inferred automatically from the managed class model your wrote, by reflection. So the schema declaration that remains to do for you is:

* You must name the root classes of object graphs explicitly
* You must name subclasses of `open` classes which are used as property types or as generic type arguments, because Hardgraph can only tell at runtime which classes are actually available.
* You can define certain classes as either reference types or value types by default.
* You can override class-specific "value" or "reference" settings for each property.
* You can define which properties of a class should hold soft references and which hold hard references (see below).
* You can override decoding and encoding behavior of your classes by supplying custom codecs.
* You can override how objects are instantiated after their data is read from persistent storage.
* You can override how objects of you classes expose their identity.
* You can decide which of the properties of your classes should be resolved lazily.
* You can supply information on how to deal with historical objects in the store, when their class definitions have evolved.

### Reference vs. Inline Value
Hardgraph can deal with an object you want to store in two basic ways:

#### Reference Types
In this mode, an object retains its identity across persistent storage. It is saved individually in the primary storage index and
can be addressed later by its UUID and version. Wherever it occurs in the stored object graph, a reference record is saved in the 
parent object's data that will be resolved automatically when the parent object is retrieved from the store later.
References come in two subtypes: Soft References and Hard References.

Soft References always point to the latest version of the referenced object, and Hard References reference a distinct version of an object. Let's say you have a "Person" class, and this "Person"
has an "Address":
```kotlin
data class Address(override val id: UUID, val street: String, val town: String) : Identifiable
data class Person(override val id: UUID, val name: String, val address: Address) : Identifiable
```
Register `Person` as a root and configure its `address` property when opening the store.
```kotlin
val store = ObjectStoreBootstrap.open(Path.of("people.mv")) {
    referenceClass<Person> {
        property(Person::address) { softReference() }
    }
}
```

To try the hard-reference case, use `hardReference()` in the same registration and start with a separate file. Then create a person and store it:
```kotlin
val arthursId = UUID.randomUUID()
val addressId = UUID.randomUUID()
val originalAddressRevision = store.session {
    val arthur = Person(arthursId, "Arthur", Address(addressId, "street 1", "town 1"))
    put(arthur)
    checkNotNull(latestId(addressId))
}
```
At some point later, you update Arthur's address because he has moved:
```kotlin
store.session {
    val arthur = get(arthursId, Person::class)
    put(arthur.address.copy(street = "different street"))
}
```
This appends a revision to the address history. Arthur's stored record stays the same. When you read Arthur later, the result depends on whether the model configures `Person.address` with `softReference()` or `hardReference()`:
```kotlin
store.session {
    val arthur = get(arthursId, Person::class)
    val arthursAddress = arthur.address
    val isSoft = arthursAddress.street == "different street" // true if "Person.address" was registered as Soft Reference
    val isHard = arthursAddress.street == "street 1" // true if "Person.address" was registered as Hard Reference
}
```

#### Inline Value Types
Value types are always stored inline with their parent objects. They don't retain an individual identity, and when read
from the store, they end up as duplicate objects even if their data is the same.

In a separate example, Arthur and Tricia live in the same place, so they share the same address:

```kotlin
val arthursId = UUID.randomUUID()
val triciasId = UUID.randomUUID()
val addressId = UUID.randomUUID()
store.session {
    val address = Address(addressId, "7, Baker Street", "London")
    val arthur = Person(arthursId, "Arthur", address)
    val tricia = Person(triciasId, "Tricia", address)
    
    put(arthur)
    put(tricia)
}
```

If we assume that Arthur and Tricia keep sharing the address even if it changes (because they both move together to a new house),
we would declare the `Person.address` property as a reference. If we declared `Address` as a value type or the `Person.address` 
property as an inline value, Arthur and Tricia would each get a distinct address instance with equal data when read back. An inline address can also omit
the `id` property from `Address`:

```kotlin
data class Address(val street: String, val town: String)
```

### Instantiation strategies
By default, Hardgraph expects your classes to have a primary constructor that can initialize all persistent properties.
With this default behavior, Hardgraph will use this constructor to restore an object from the storage when it is about to be read, and it will
only persist the contents of the properties which are initialized by the primary constructor. Objects are then assumed to be immutable, updates to their
persistently stored representation always result in a new version, properties are never modified directly.

This has been made the default behavior because it fits the common Kotlin way of programming and functional approaches well. 
In particular, Kotlin `data` classes work like this, but it is also the normal way for other classes in Kotlin.

However, for legacy uses or when you cannot provide a value constructor in this way, you can also activate a strategy that
accesses properties directly. And another one accesses Java fields directly.

```kotlin
val store = ObjectStoreBootstrap.open(Path.of("people.mv")) {
    builderProvider(ProviderId("builder"),PropertySetterObjectBuilderStrategy()) // can be supplied globally for the whole store
    referenceClass<Person> {
        builderProvider(ProviderId("builder")) // can also be applied on individual classes
    }
}
```

### Lazy resolution of references

To load Arthur's address only when it is accessed, you must frist make sure that the class that owns the property, `Person`, is processed by Hardgraph's bytecode enhancemnent step. Add its binary class name and the property name to `META-INF/lazy-references.txt` in the model's class directory or JAR. If `Person` is in the `example` package, the manifest entry is:

```text
example.Person#address
```

Run the [build-time enhancer](LAZY-LOADING.md#running-the-build-time-enhancer) or start the JVM with the [startup agent](LAZY-LOADING.md#running-the-startup-agent). Then enable lazy loading in the store registration:

```kotlin
ObjectStoreBootstrap.open(Path.of("people.mv")) {
    referenceClass<Person> {
        property(Person::address) { softReference(lazy = true) }
    }
}.use { store ->
    store.session().invoke {
        val arthur = get(arthursId, Person::class)
        println(arthur.name)           // Reads only the person.
        println(arthur.address.street) // Fetches the address on first access.
    }
}
```

For a soft reference, Hardgraph selects the latest visible address revision when it loads Arthur and defers fetching that revision. Use `hardReference(lazy = true)` to defer fetching an exact revision, or `lazyResolution()` to keep the property's inferred or stored reference kind. The lazy setting is runtime configuration and requires no schema migration. Access an unresolved reference while its originating transaction is still open. If you try to access a property and this triggers fetching its value in the background, it will throw an exception if it isn't in an active transaction.

### Accessing historical data

When Arthur moved, we appended an address revision in the same history. Use the saved `originalAddressRevision` to read the address at `"street 1"`. Passing the stable UUID `addressId` to `get` reads the latest visible revision.

```kotlin
ObjectStoreBootstrap.open(Path.of("people.mv")).use { store ->
    store.session().invoke {
        val original = get(originalAddressRevision, Address::class)
        val latest = get(addressId, Address::class)
        println(original.street) // street 1
        println(latest.street)   // different street
    }
}
```

If a later version of the same `Address` class renames `street` to `streetAddress`, register the rename when opening the existing store.

```kotlin
data class Address(
    override val id: UUID,
    val streetAddress: String,
    val town: String,
) : Identifiable

ObjectStoreBootstrap.open(Path.of("people.mv")) {
    referenceClass<Address> {
        property(Address::streetAddress) { renamedFrom("street") }
    }
}.use { store ->
    store.session().invoke {
        println(get(originalAddressRevision, Address::class).streetAddress) // street 1
    }
}
```

Hardgraph uses the layout recorded with the original revision to read the bytes and binds the old field to the current constructor.

For a class-level migration, define a read-only model that matches the old layout and register it with `historicName()`. For example, `referenceClass<LegacyAddress> { historicName("example.Address", versions = 0u..0u) }` binds the first stored layout of `example.Address` to `LegacyAddress`. Read the original with `get(originalAddressRevision, LegacyAddress::class)`, then convert it to the current writable model. See [Reading historical classes](#reading-historical-classes) for binding multiple layouts.



## Basic Usage

### Opening an object store

`ObjectStoreBootstrap.open(path)` creates or reopens a file using the first `ByteStoreFactory` that Java’s `ServiceLoader` discovers on the thread context class loader. The optional trailing lambda is the usual `ClassRegistryBuilder` DSL. On reopen, the bootstrap reads the committed schema before applying your registrations. Closing the returned `ObjectStore` releases its backing file.

```kotlin
import java.nio.file.Path
import java.util.UUID
import net.codesup.hardgraph.core.store.ObjectStoreBootstrap

data class Note(val text: String)

ObjectStoreBootstrap.open(Path.of("notes.mv")) {
    /**
     * Register a Kotlin root class as a reference type.
     */
    referenceClass<Note>()
}.use { store ->
    val historyId = UUID.randomUUID()
    store.session {
        put(historyId, Note("Hello"))
        check(get(historyId, Note::class).text == "Hello")
    }
}
```

Use `SessionAccess` as the receiver or parameter of business logic that reads and writes objects. It exposes object and index operations. Both a local `Session` and the injectable `JtaSession` implement `ScopedSession`, so the same `session { … }` syntax works with either owner.

Business logic can read `isRollbackOnly` to check the current transaction, including rollback requests from other JTA participants. It can call `setRollbackOnly()` and return a normal result. In a local scope, Hardgraph then rolls back before returning that result. Otherwise the scope commits on success and rolls back if an exception escapes. It always closes the session. Explicit `session.use { … }` with manual completion is still available. In JTA, the scope joins the active transaction. A successful block returns its result immediately and its writes commit when the coordinator commits. An exception escaping the block marks the enclosing transaction rollback-only, even if the caller catches it afterward. In JTA, `SessionAccess.setRollbackOnly()` marks the enclosing transaction through the coordinator. An explicit attempt to commit a marked transaction is rejected by either owner.

### Opening MVStore with backend-specific settings

Both the SE BOM and the individual dependency setup above make `MVStoreOptions` available to the bootstrap. The bootstrap selects a provider that supports these settings. The provider dependency remains `runtimeOnly`, and the trailing lambda configures the model.

```kotlin
import net.codesup.hardgraph.mvstore.MVStoreOptions

ObjectStoreBootstrap.open(
    Path.of("notes.mv"),
    options = MVStoreOptions(pageSplitSizeBytes = 4096, forceOnCommit = false),
) {
    referenceClass<Note>()
}.use { store ->
    // Open sessions here.
}
```

Other backends can publish their own `ByteStoreOptions` class and implement `TypedByteStoreFactory<TheirOptions>` in the runtime module. Return `TheirOptions::class.java` from `optionsType` and register the factory in `META-INF/services/net.codesup.hardgraph.core.store.ByteStoreFactory`. The same `open(path, options) { ... }` entry point selects the first provider whose options type accepts the supplied instance.

`pageSplitSizeBytes` accepts a positive integer and defaults to 16 KiB. The setting applies to page splits during writes. You can reopen the same file with either target. Each open file can retain one additional chunk write buffer with a capacity above 4 MiB and up to 16 MiB for reuse across commits. The adapter uses stock H2 and writes the standard MVStore file format.

By default, each MVStore commit waits for the database file to be forced to storage. Set `forceOnCommit = false` to skip that force. A successful commit still writes the transaction and makes it visible to other sessions, but recent acknowledged writes can be lost after an OS crash or power failure. This setting applies to data, schema, and maintenance transactions for that store instance and can be changed on reopen.

Commit and rollback end the session. If graph encoding fails, the transaction becomes rollback-only. Attempting to commit then discards all pending writes, including earlier successful puts, and throws. Closing an open MVStore session rolls back pending writes. The local session API also exposes `find`, `findAll`, `query`, and `delete`.

### Preparing and recovering an MVStore transaction

A storage coordinator can call `ServerSession.prepare(PreparedBranchId(formatId, globalId, branchQualifier))` on a typed write. This stages pending schema changes with the object graph, reserves the required schema heads and ends the session. A return of `true` means the branch is durably prepared. A read-only branch returns `false` and is already complete.

After reopening the file, use `RecoverableByteStore.preparedBranches()` and apply the coordinator’s decision with `commitPrepared(id)` or `rollbackPrepared(id)`. Recovery operates on stored bytes and requires no model registration. A resolution returning `false` means that ID is absent from the in-doubt set. The coordinator remains responsible for recording the decision. Prepare and both recovery decisions force the file even with `forceOnCommit = false`. Ordinary local and JTA one-phase commits retain their configured force policy.

A prepared writer can hold schema and record locks. Resolve outstanding branches before garbage collection or index maintenance. Preparing a write during an online index rebuild is rejected. The JTA adapter uses the normal session commit for a single resource. When a coordinator requests two-phase commit, it prepares each participating MVStore and resolves its branch by Xid. A read-only vote finishes that branch during prepare. A backend without the recovery capability votes rollback when asked to prepare.

### Registering XA recovery

Configure the transaction manager to keep its durable decision log and to reacquire each participating store after restart. Import `net.codesup.hardgraph.jta.recoveryResource` and call `reopenedByteStore.recoveryResource()` on each `RecoverableByteStore`. The returned `XAResource` can scan and resolve prepared branches independently of a user transaction or runtime model. Keep the byte store open while the coordinator uses that handle.

For Narayana, supply these handles through an `XAResourceRecoveryHelper` registered with its `XARecoveryModule`. Use the same stable, distinct resource name for each store on enlistment and recovery. The optional trailing resource wrapper on `JtaObjectStore` lets a container attach that name. Configure Narayana to persist the wrapper name in its resource record so it can also recognize a store that already committed before a crash. The [two-JVM recovery test](jta/src/test/kotlin/net/codesup/hardgraph/jta/NarayanaCrashRecoveryTest.kt) shows a complete standalone configuration.

### Named equality indexes

Register an extractor in the model DSL. Give both its behavior and its key encoding stable provider IDs. Create the index explicitly once, before or after writing objects.

```kotlin
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.store.IndexKey

val byWord = ProviderId("note.words", 1u)
val utf8 = ProviderId("utf8", 1u)
ObjectStoreBootstrap.open(Path.of("notes.mv")) {
    referenceClass<Note>()
    indexProvider(byWord, Note::class, utf8) { note ->
        note.text.lowercase().split(" ").filter(String::isNotBlank).map(IndexKey::text)
    }
}.use { store ->
    store.createIndex("words", byWord)
    store.session().use { session ->
        val matches = session.lookupIndex("words", IndexKey.text("hello"))
        val notes = matches.map { session.get(it, Note::class) }
    }
}
```

An index covers every stored object revision in one class layout history, including unpinned revisions and generic instantiations. A provider emits zero or more distinct keys. Equality lookup returns matching exact `VersionId`s in primary-key order, once per revision. Use `IndexKey.text` for UTF-8 or `IndexKey.bytes` for a canonical binary encoding, including a framed composite key. Register the same provider when reopening for writes. Lookups, deletion, and garbage collection use persisted entries and work without the extractor.

For binary extraction, use `binaryIndexProvider(id, type, keyFormat) { input -> ... }`. The input contains the revision ID, exact stored type and layout descriptor, outgoing hard-reference IDs, and a bounded payload reader. Both provider forms must reproduce the same keys on live writes and rebuilds. Use revision-local persisted fields, inline values, or reference IDs. Following soft references, reading transient JVM properties, or depending on mutable external state breaks that contract. Bump the extractor version when key selection changes.

Index entries commit and roll back with object writes, cascaded deletions and collection. A low-level insert of a new indexed revision must supply a key set for each applicable `IndexDefinition` from `ByteStoreSession.indexes()`, including an empty set when appropriate. Missing or outdated definitions reject the insert. Ordinary predicate queries continue to scan.

Call `store.rebuildIndex("words")` to recompute the persisted definition, pass a replacement provider ID to change versions, or call `store.dropIndex("words")` to remove it. Call these operations outside an open session or ambient JTA transaction. MVStore serves the old index during rebuild backfill and catch-up. It drains sessions to start change capture and again to publish the replacement. Creation and drop use exclusive access. Reopening after an interruption keeps the last published index.

### Revisions and references

For session-managed revisions, use `put(historyUuid, value)` or implement `Identifiable` with a UUID `id` and call `put(value)`. The session consults the destination history and appends after its latest visible revision. Read by UUID with `get(historyUuid, Note::class)` or keep the returned `VersionId` for exact reads. The exact-revision overload `put(versionId, value)` skips the latest-revision lookup. Existing models that expose a `VersionId` property can implement `RevisionIdentifiable` to retain explicit revision handling.

Use `putIfCurrent(expectedRevision, value)` for an optimistic edit in an MVStore transaction. Pass the exact revision the caller edited. If the history head changes before commit, Hardgraph rolls back the transaction and throws `RevisionConflictException`. The check also applies to single-phase XA commit. Checked writes are currently unavailable in transactions that require XA prepare.

Use `putMerged(baseRevision, proposedValue)` to merge independent edits with the current head. Hardgraph compares stored fields by stable property ID, compares hard and soft reference tokens without following them, and checks the merged write against the head it compared. Compatible inline values, fixed content slots, and maps with supported scalar keys merge recursively. Lists and opaque payloads compare as whole values. Competing edits throw `RevisionMergeConflictException` with the path and the base, current, and proposed values. Keep the base revision available and retry in a fresh transaction if the head advances again before commit.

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

Call `publishSchema()` on the configured object store to commit all explicitly registered write layouts and their dependencies, including classes with no stored instances. Standard codecs and collection factories are available in the runtime registry. Their layouts enter the persisted schema when the application registers them, a published layout depends on them, or an automatic write uses them. Previously published schema revisions remain available after reopening.

```kotlin
val schema = ObjectStoreBootstrap.open(Path.of("receipts.mv")) {
    referenceClass<Receipt>()
    valueClass<PaymentStatus>()
}.use { store ->
    store.publishSchema()
    store.byteStore.readSchema()
}
```

Publication runs in its own transaction. A transactional index compares each class history’s head with the expected predecessor. A competing successor rolls back the publication and its pending writes. An `ObjectStore` remembers exact layout revisions after their publishing transaction commits. In automatic mode, later sessions still traverse layout dependencies and check the indexed head before reusing a remembered revision. A rolled-back publication can be retried. Historical replacement classes serve as read bindings, and the standard value-type bootstrap supplies its collection, array and scalar layouts. By default, opening the store only configures the registry, and writing objects persists the layouts they use.

To require separate schema publication, pass `SchemaPublicationMode.Explicit` to `ObjectStoreBootstrap.open`. Register application-defined concrete runtime types that can occur in the graph. If a declared collection is written using a concrete implementation such as `ArrayList`, include that implementation among the publication roots.

```kotlin
ObjectStoreBootstrap.open(Path.of("receipts.mv"), SchemaPublicationMode.Explicit) {
    referenceClass<ReceiptBatch>()
    type(ArrayList::class) {}
}.use { store ->
    store.publishSchema()
    store.session().use { session ->
        session.put(batch)
        session.commit()
    }
}
```

In this mode, `put()` rejects an unpublished layout anywhere in the graph and marks the transaction rollback-only. Creating an index also requires its target schema to be published. On reopen, matching published layouts are available immediately. Each writer checks the current heads of the layouts it used and their dependencies before commit, including dependencies of nullable fields whose values were absent. An unrelated schema change can proceed independently.

### Inspecting and binding a stored schema

For explicit snapshot binding, the examples below use `bytes`, an open `ByteStore` available as `store.byteStore` within the bootstrap’s `use` block. Typed views created with `bytes.objectStore(...)` share that backing store and its lifetime. The stored schema, layout descriptors, and wire-format types live in `core`.

```kotlin
val schema = bytes.readSchema()
val head = schema.latest("example.Receipt")
val revisions = head?.let { schema.history(it.id.objectId) }
val descriptor = schema.layout(layoutVersionId)
val fields = bytes.session().use { schema.readPayload(it.load(receiptId)) } // import net.codesup.hardgraph.core.meta.persistent.readPayload

val reader = bytes.objectStore(schema)
val writer = bytes.objectStore(schema) { referenceClass<Receipt>() }
```

The snapshot contains committed layout descriptors, including field order, type references and history links. It can be inspected after closing the store and requires only Hardgraph's metadata reader. Pass a snapshot from the same store to `objectStore(schema)` to bind ordinary domain classes on demand as records are read. A missing JVM binding is reported when needed. Configure custom decoders or historical aliases in the binding block. Explicit write registrations and their dependencies derive candidate layouts from current classes. The existing `objectStore { ... }` convenience also discovers available stored classes for writing.

Each layout revision records its payload encoding and inline type tag. The structural reader returns ordered property maps, sequence lists, lists of map-entry pairs in wire order, and enum names. Hard and soft references yield a `VersionId` and a history UUID respectively. A polymorphic inline value carries its runtime layout ID. A different runtime layout also carries its resolved type arguments, so the reader can handle reordered generic parameters without inspecting a JVM superclass.

Object headers identify the exact schema revision used to write each record. Each revision also stores a `wireLayoutId`, the ID of the revision in its history that introduced its current wire layout. Use `schema.wireLayout(schemaId)` to inspect physical slots in stream order. Consecutive revisions can share this layout across changes to declaration metadata or builder providers. An inline field depends on its target’s wire format. Hard and soft reference declarations identify the target class history by UUID. A new target revision leaves the referring schema revision and its wire layout reusable. Each referenced record supplies its exact schema revision at read time. Inline declarations and supertype edges retain exact revision IDs.

Typed reads bind the exact schema revision to a JVM class and builder. For ordered properties, an object-builder factory can implement `validateReadBinding` to check the actual JVM properties, including inherited fields, before constructing an instance. A setter-based builder can require writable properties here. Schema inspection and structural reads work independently of those binding requirements.

Enum layouts store the allowed names in sorted order. Enum payloads use a length-prefixed UTF-8 name. Adding or removing a symbol changes the layout revision. Custom scalar codecs can declare `formatId` and `formatVersion` in `simpleValueClasses`. The defaults are the JVM binary name and version one. Choose a distinct ID when replacing an existing format, and increment its version when the byte representation changes. For raw class-level encoder or decoder overrides, declare `codecFormat("example.money", 1u)`. The structural reader includes Hardgraph’s standard scalar codecs and accepts application readers keyed by the exact format ID and version.

A transient property keeps its position in the ordered schema and contributes zero payload bytes. For example:

```kotlin
data class AClass(val a: String, val b: BigInteger = BigInteger.valueOf(15), val c: String)

referenceClass<AClass> {
    property(AClass::b) { transient() }
}
```

Reading a revision invokes the constructor with the stored values of `a` and `c`. Kotlin evaluates the default for `b` on each construction. Setter and field builders preserve values initialized by the bound class. A nullable property without a declared default receives null. A required property without either needs a supplier, for example `transient(ProviderId("example.b", 1u)) { BigInteger.TEN }`, or registration fails. Each property schema stores the selected provider name and version. On reopen, register implementations with `transientDefaultProvider(id) { ... }` for each version you want to read. Use `transient(id)` to select an already registered supplier. Selecting a new supplier version creates a schema revision that can share the same wire layout. Use `persistent()` to restore payload storage in a later layout revision.

`schema.orderedProperties(layoutId)` includes transient and inherited properties. Each entry exposes `hasDeclaredDefault` and its `transientDefault` policy. Kotlin default expressions and supplier lambdas execute in the bound application. Schema-only payload reads return the fields physically present in the revision.

Each `ClassLayout` and stored layout revision exposes its declared `typeParameters` in declaration order. Each declaration contains its name, variance, and upper bounds. Bounds preserve nested type arguments, use-site projections, stars, and nullability. Property types and recursive bounds such as `T : Comparable<T>` refer to a parameter by index. Use `slot.resolve(layout.typeParameters)` with the layout revision that owns the reference.

The builder automatically registers non-primitive classes named in bounds, including classes used only inside nested arguments. Explicit schema publication and ordinary object writes persist these dependencies. The registry also discovers the permitted children of Kotlin and Java sealed types, recursively through sealed branches. Calling `publishSchema()` includes these layouts even before any instances are written. Register additional runtime subtypes of open classes or interfaces when they are not otherwise reachable through the model.

The standard bootstrap uses the stable UUID supplied by `Identifiable`, the exact revision supplied by `RevisionIdentifiable`, and weak JVM reference identity to track instances without an explicit revision. Use `identityManagerFactory(...)` in the model DSL to override this default. Register each independent graph root and let the builder follow its declared property types.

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

When one current class can read every layout revision under a former JVM binary name, add `type<NewClass> { readAlias("old.package.OldClass") }` to bind existing revisions for reads while keeping the current class writable. Fresh stores can use the same configuration. If the old class name was also its SimpleCodec format ID and the wire format is compatible, use `readAlias("old.package.OldClass", simpleCodecFormatVersion = 1u)` to register both aliases. Register the current codec first. For a different historical format ID, use `simpleCodecFormatAlias<NewClass>(formatId, formatVersion)` separately.

Use `historicName` for a dedicated, read-only migration class. For example, suppose the first stored layout of `example.Receipt` contained a number and the second added a note. Bind each layout to a class matching its fields, and register the current model separately for writes.

```kotlin
data class LegacyReceiptV1(val number: Int)
data class LegacyReceiptV2(val number: Int, val note: String)

val objects = bytes.objectStore {
    referenceClass<LegacyReceiptV1> { historicName("example.Receipt", versions = 0u..0u) }
    referenceClass<LegacyReceiptV2> { historicName("example.Receipt", versions = 1u..1u) }
    referenceClass<CurrentReceipt>()
}
```

The inclusive ranges count **schema revisions** from zero, oldest first. Each selected layout must have a single reader. Omit `versions` when the stored name has exactly one layout revision. A historical registration requires a matching stored revision, so it belongs in the configuration used to open the store being migrated.

Read a record written with the second layout using `session.get(oldId, LegacyReceiptV2::class)`. After converting it to a `CurrentReceipt`, use `session.put(oldId.next(), migratedReceipt)` to continue the same object history. Stored fields are read in their historical order and matched by name. The ordinary constructor builder accepts additional optional parameters. Supply the original decoder for custom wire encodings.

If the current class can read the later layouts, give it a ranged alias and reserve the earliest layout for migration:

```kotlin
referenceClass<LegacyReceiptV1> { historicName("example.Receipt", versions = 0u..0u) }
referenceClass<CurrentReceipt> { readAlias("example.Receipt", versions = 1u..UInt.MAX_VALUE) }
```

The alias keeps `CurrentReceipt` writable under its current name. Omitting `versions` from `readAlias` claims the entire former history. Overlapping claims on a stored revision fail at registration.


## Modules

Published coordinates below use `VERSION` as a placeholder for the Hardgraph release you select.

| Maven coordinates | Role |
| --- | --- |
| [`net.codesup.hardgraph:hardgraph-core:VERSION`](core/) | Object sessions, class registration and layout metadata, binary codecs, and the `ByteStore` backend interface. |
| [`net.codesup.hardgraph:hardgraph-mvstore-api:VERSION`](mvstore-api/) | Typed MVStore settings for applications using runtime provider discovery. |
| [`net.codesup.hardgraph:hardgraph-mvstore:VERSION`](mvstore/) | File-backed H2 MVStore implementation using `TransactionStore`, with separate maps for object records and metadata. |
| [`net.codesup.hardgraph:hardgraph-jta:VERSION`](jta/) | Jakarta Transactions integration with injectable sessions, single-resource commit, and XA two-phase commit and recovery for MVStore. |
| [`net.codesup.hardgraph:hardgraph-mvstore-se-bom:VERSION`](hardgraph-mvstore-se-bom/) | Maven platform for the local Java SE stack, comprising the API, typed options, and MVStore provider. |

The [Payara Micro example](examples/timebill-web/README.md) injects a transactional Hardgraph session into a stateless REST resource and browses the Timebill schema. The [transactional CDI example](examples/timebill-cdi/README.md) serves the same browser using a request-scoped REST resource and Jakarta Transactions. The [standalone Ktor example](examples/timebill-ktor/README.md) uses local Hardgraph transactions and includes a startup comparison of all three applications.

The repository also includes [diagram tooling](maintenance/) and the [Timebill comparison fixture](timebill-fixture/README.md).

Regenerate the [Timesheet diagram](maintenance/examples/timesheet.svg) with `./gradlew :maintenance:timesheetDiagram`. For another class, call `ClassLayoutDiagram(registry).render(registry.layoutFor(MyClass::class))`.

For a self-contained HTML view, call `ClassLayoutDiagram(registry).renderHtml(layout, maxDepth = 2)`. Depth zero shows the selected layout. Each additional level follows hard and soft references in wire order, including those inside inline values. The [Timesheet HTML example](maintenance/examples/timesheet.html) is generated by the same Gradle task.

For a measured single-band diagram, use `ClassLayoutDiagram(registry).render(revisionId, byteStoreSession)` or pass a loaded `StoredObject`. Set `includeHeader = true` on either overload to prepend the MVStore record header on the same byte scale. The offset ruler starts at the first displayed byte and appears only on stored revisions. The [Timesheet](maintenance/examples/timesheet-revision.svg) and [Task](maintenance/examples/task-revision.svg) examples can be regenerated from the local migrated fixture with `./gradlew :maintenance:timesheetRevisionDiagram`. Custom inline scalar formats can supply a schema reader through the `scalarReaders` constructor argument.

Standard bootstrap registers `BigDecimal` and `BigInteger` as final inline values for new layouts. Each non-null inline occurrence saves the 32-byte runtime layout ID and requires an exact runtime class. To enable polymorphism for either type, use `valueClass<BigDecimal> { finalInline(false) }` or `valueClass<BigInteger> { finalInline(false) }`. Reopening preserves the published policy. To switch an existing tagged layout to compact encoding, explicitly call `finalInline()` for that type.

A simple codec can publish an optional `Content<StoredTypeRef>` using the `content` registration argument or builder property. Standard bootstrap describes `BigInteger` as a count followed by signed two’s-complement bytes, and `BigDecimal` as the same counted unscaled value followed by a four-byte scale. Diagrams and `schema.readStructuralPayload(record)` use the persisted description. Typed reads, writes, and `schema.readPayload(record)` keep the scalar implementation. A description-only revision retains its wire format ID and version.

Standard bootstrap also describes the wire formats for `Duration`, `Instant`, `LocalDate`, `ZoneId`, `ZonedDateTime`, `Year`, `YearMonth`, `MonthDay`, and `Period`. The `ZonedDateTime` body contains an instant followed by the zone ID string. The compact `LocalTime` and `ZoneOffset` codecs select fields based on previously written bytes. Those two formats and their composites (`LocalDateTime`, `OffsetTime`, and `OffsetDateTime`) remain opaque.

## Building from Source

The Gradle build targets JDK 25. Run `./gradlew build` to build the library modules or `./gradlew check` to run their checks and tests.

### Application dependencies

For a local Java SE application, the SE BOM supplies the core API and typed MVStore settings at compile time and the MVStore provider at runtime. The examples use release `0.5.0`.

**Gradle Kotlin DSL**

```kotlin
repositories { mavenCentral() }

val hardgraphVersion = "0.5.0"
dependencies {
    implementation(platform("net.codesup.hardgraph:hardgraph-mvstore-se-bom:$hardgraphVersion"))
}
```

**Maven** — add this entry under `<dependencies>` to pull in the local stack. Importing the BOM under `<dependencyManagement>` with `<scope>import</scope>` only manages versions and requires separate dependency declarations.

```xml
<dependency>
    <groupId>net.codesup.hardgraph</groupId>
    <artifactId>hardgraph-mvstore-se-bom</artifactId>
    <version>0.5.0</version>
    <type>pom</type>
</dependency>
```

To select libraries individually, use the following Gradle dependencies with the same `hardgraphVersion`. The typed settings API transitively exposes `hardgraph-core`. Applications using only the default settings can depend directly on `net.codesup.hardgraph:hardgraph-core:$hardgraphVersion` at compile time.

```kotlin
dependencies {
    implementation("net.codesup.hardgraph:hardgraph-mvstore-api:$hardgraphVersion")
    runtimeOnly("net.codesup.hardgraph:hardgraph-mvstore:$hardgraphVersion")
    // Add when integrating with Jakarta Transactions:
    // implementation("net.codesup.hardgraph:hardgraph-jta:$hardgraphVersion")
}
```

Publication instructions are in the [release guide](RELEASING.md).

## Implementation delta

| Concept | Implemented today | Remaining scope |
| --- | --- | --- |
| Storage and transactions (§§3, 16) | `ByteStore` and `ByteStoreSession` abstract version-keyed reads, writes, deletes, scans, commit, and rollback. MVStore commits object records and class metadata together. Tests cover reopen, rollback, overlapping sessions, and cleanup of unfinished transactions. | Sorted range and batch APIs, an explicit snapshot API, and a documented object-level isolation contract. MVStore is the sole production backend. |
| Entities, values, and immutable objects (§4) | `referenceClass` and `valueClass` set reference or inline encoding. Property and generic-argument overrides are available. The default builder reconstructs immutable Kotlin objects through their primary constructors. | General support for immutable Java domain classes. The extension points allow custom codecs and builders, and built-in codecs cover selected Java types. |
| UUID identity and graph updates (§§4–6) | The standard bootstrap uses stable UUIDs for `Identifiable` objects and exact revision IDs for `RevisionIdentifiable` objects. Other objects receive generated history UUIDs tracked by weak JVM reference identity per layout. Hard references encode the exact version, and soft references encode the history UUID and resolve the latest visible revision. Reads of the same version within a session reuse its decoded instance. Builders with early instances support cycles through references. | Automatic identity transfer to immutable copies, matching original and replacement graph nodes, a graph-update API, and compact internal reference IDs. |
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

This assessment is based on the production code and existing tests. Run `./gradlew --offline check` from the repository root to check all modules. The test suite validates current behavior, including reopening stores with historical layouts and committing or rolling back through JTA. No performance measurements were run.

## Jakarta REST service

The `hardgraph-web` JAR exposes a Hardgraph store through Jakarta REST 4.0 on Jakarta EE 11. The application supplies a Jakarta REST `@Provider` implementing `ContextResolver<ObjectStore>`. It opens one store with `ObjectStoreBootstrap.open(path) { ... }`, registers its domain model and index providers, and closes the store on undeploy. Register the provider and `HardgraphResource` in your Jakarta REST `Application`. Package the storage backend as a runtime dependency in the WAR. The application controls authentication and authorization for the exposed store. See the [provider](examples/rest/src/main/kotlin/net/codesup/hardgraph/example/rest/NotesProvider.kt) and [REST application](examples/rest/src/main/kotlin/net/codesup/hardgraph/example/rest/NotesApplication.kt).

Build the JAR and deployable example with `./gradlew :hardgraph-web:jar :examples:rest:war`, or launch the notes example locally:

```sh
./gradlew :examples:rest:runPayara -PstoreFile=/tmp/notes.mv -PhttpPort=8080
```

Open `/api/` in a browser to browse the store. Select a ClassLayout name for its schema diagram, or **Stored objects** alongside it to browse every object revision written with that exact layout. This works without an index and includes all generic instantiations. You can also select an index and a key to open a matching revision. Printable UTF-8 keys appear as text and binary keys as base64url.

All paths below are relative to the application base, `/api/` in the example. Successful responses support `application/json` (default), `application/xml`, and `text/html` through the HTTP `Accept` header. Writes consume JSON.

| Method | Path | Result |
| --- | --- | --- |
| GET | `objects/{history}` or `objects/{history}/{revision}` | Latest or exact record with links to itself and its exact schema |
| GET | `meta/{history}` or `meta/{history}/{revision}` | Current or exact schema. HTML shows the selected revision as an SVG band diagram with a legend and links to the wire layout and predecessor. |
| GET | `meta/{history}/{revision}/objects` | HTML list of matching revisions with links to their stored object diagrams. |
| GET | `indices/{name}/{key}` | Matching exact object revision links. The default key encoding is UTF-8. Use `?encoding=base64url` for binary keys. |
| POST | `objects` | Create a pinned object with a new history and revision |
| POST | `objects/{history}` | Append a revision to an existing history |
| PUT | `objects/{history}/{revision}` | Create at a supplied UUID and UUIDv7 address. An occupied address returns 409. |

The HTML object view shows the actual revision bytes in a scrollable SVG band above its properties. In both the diagram and the property list, hard references link to exact revisions and soft references link to histories. On MVStore, select **Show binary record header** or append `?includeHeader=true` to either object URL. The toggle stays on the displayed revision, even when opened from a history URL.

For example, create a note, then retrieve the exact URL from the response's `Location` header:

```sh
curl -i http://localhost:8080/api/objects \
  -H 'Content-Type: application/json' \
  -d '{"type":"net.codesup.hardgraph.example.rest.Note","value":{"title":"First note"}}'

curl http://localhost:8080/api/indices/title/First%20note -H 'Accept: text/html'
```

Use a registered, concrete, non-generic root type name. Supply persistent properties by stored name. Omitted nullable properties become null, and transient properties use the registered builder policy. For an `Identifiable` root the resource supplies its history UUID. For a `RevisionIdentifiable` root it supplies the exact revision ID. Collections and content groups use JSON arrays. A polymorphic inline value can specify its registered runtime class as `{"@type":"example.Concrete","value":...}`. A scalar format needs a JSON representation as well as a binary reader. The service uses Jakarta JSON Binding for application scalar values and the registered SimpleCodec readers for stored formats.

A hard reference such as `Note.citation` takes `{"href":"objects/{history}/{revision}"}`. A soft reference such as `Note.follow` takes `{"href":"objects/{history}"}`. Clients can also reuse the absolute links returned by the service. Links resolve inside the application's store. Unknown resources return 404, malformed addresses or reference inputs return 400, and an unsupported response media type returns 406.
