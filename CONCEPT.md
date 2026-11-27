# Architecture concept for a JVM-native object database with support for distribution

**Status** — Concept and requirements definition

**Target platform** — Kotlin/JVM and Java

**Candidate storage engines** — H2 MVStore, with HSQLDB-based approaches, RocksDB, or other key-value engines as alternatives

**Purpose** — Technical context for designing, planning, and implementing a new object database.

[German original](CONCEPT_de.md)

---

# 1. Project vision

The goal is a high-performance embedded object database for Kotlin and Java applications that can eventually operate across multiple nodes.

The database should provide:

1. Native support for immutable Kotlin and Java objects.
2. Global, durable identity for persistent objects, independent of JVM instances and storage locations.
3. Identity-preserving updates to entire object graphs.
4. A compact, schema-dependent binary format with as little metadata in the payload as possible.
5. A distinction between objects with identity and embedded value types.
6. Persistent, versioned metadata for Java and Kotlin class structures.
7. Secondary indexes defined by functions.
8. Optimistic concurrency control through structural comparison of object states.
9. Local caching, replication, and distributed storage built on the same core implementation.
10. Optional bytecode enhancement for transparent management of object identities and lazy references.

The domain model should have minimal coupling to the persistence infrastructure. As a general rule, domain classes should require no special base classes, infrastructure interfaces, or explicit persistence fields.

## 1.1 Design principles

The architecture distinguishes:

- **Logical object identity.** Which persistent object does this instance represent?
- **Object state.** What values do its properties hold at a particular time?
- **Object revision.** Which persisted state or commit does a reference identify?
- **Schema.** How should types, properties, and references be interpreted?
- **Binary representation.** How is the state physically stored?
- **Storage location.** Which local or remote node holds a representation?

These concerns should remain independent wherever possible. A persistent object may have several immutable JVM representations with different states while retaining its global identity.

---

# 2. Historical and technical background

## 2.1 Embedded databases considered

The investigation covered H2, HSQLDB, Apache Derby, and SQLite.

| Database | Architecture | Concurrent writers | Characteristics |
|---|---|---|---|
| H2 | Java, MVCC, MVStore | Yes, for changes that do not conflict | JVM-native, standalone storage engine |
| HSQLDB | Java | Yes, depending on the transaction model | Historical ties to H2 |
| Apache Derby | Java, lock-based | Yes | Project since discontinued |
| SQLite | C, optional WAL | One active writer | Mature implementation, cross-process file access |

H2 and HSQLDB share historical roots in Hypersonic SQL. HSQLDB continued development of the original codebase. Thomas Mueller later developed H2 as a largely new implementation.

## 2.2 Concurrency

Within one JVM, H2 allows multiple JDBC connections to run write transactions concurrently. It coordinates conflicts primarily at the row level. SQLite generally allows only one active write transaction, including in WAL mode.

The ability to process independent write transactions concurrently is particularly relevant to the proposed object store. Four distinct considerations are:

- Concurrency of application transactions
- Concurrent changes to internal data structures
- Concurrent physical writes
- Scaling of total throughput

Each describes a different property of the system.

## 2.3 Performance

Historical benchmarks often show substantial performance advantages for H2 over Derby and, in some cases, SQLite. Results depend heavily on:

- JDBC driver and ORM
- Transaction size
- Autocommit behavior
- Commit and synchronization strategy
- Number of concurrent threads
- Index structures
- Hardware and operating system
- Database versions

The investigation has yet to identify a sufficiently reliable, current benchmark comparing H2 MVStore, HSQLDB, and SQLite under the proposed object workloads. A dedicated benchmark suite is therefore planned.

---

# 3. Storage architecture

## 3.1 MVStore as a candidate storage core

H2 uses MVStore as its persistent storage engine. MVStore can also operate independently of the relational SQL layer. Its facilities include:

- Persistent sorted maps
- Versioned data structures
- Copy-on-write storage
- Log-structured persistence
- Transaction support through TransactionStore
- Configurable key and value serialization

The direct MVStore API offers a different level of transaction management from a full relational database. The guarantees of the chosen transaction API and its behavior under concurrent modification require verification. MVStore is a preferred candidate. The choice of engine remains open.

## 3.2 Alternative engines

Candidates for investigation include:

- H2 MVStore
- RocksDB
- MapDB
- A custom in-memory implementation, if appropriate

Domain logic should be independent of the chosen engine. A narrow storage abstraction would cover:

- Key-value access
- Sorted range queries
- Atomic transactions
- Consistent snapshots
- Persistence and commit
- Optional efficient batch writes

The interface should express the guarantees the system needs and accurately reflect what each engine can provide.

---

# 4. Object model

## 4.1 Entities and value objects

The persistent type system distinguishes two fundamental categories.

### Entities

Entities have:

- A globally unique ObjectID
- An independent persistence identity
- States that can be versioned independently
- Support for multiple references to the same entity
- Support for cyclic reference graphs
- Their own replication and caching semantics

### Value objects

Value objects have:

- No independent persistent identity
- No independently managed revision
- Semantics defined by their values
- An inline representation inside the owning object

Typical examples include:

- Integer and floating-point wrappers
- Boolean
- String
- UUID used as a value
- LocalDate
- LocalTime
- Instant
- Duration
- BigDecimal
- Application-defined immutable value classes

It should be possible to designate a type as a value object. A Kotlin data class can represent either a value object or a persistent entity.

## 4.2 Reference types

The serialization format should distinguish:

1. Embedded value objects
2. Internal references within a serialization unit
3. External references to persistent ObjectIDs

Internal references should have a compact representation. External references must work independently of local memory addresses. The format must represent both shared objects and cyclic graphs correctly.

## 4.3 Immutable objects first

Immutable objects are the primary programming model. For example:

```kotlin
data class Address(
    val city: String,
    val street: String
)

data class Customer(
    val name: String,
    val address: Address,
    val manager: Customer?
)
```

Persistent identity must be independent of JVM reference identity. A new instance produced by `copy()`, for example, can represent the same persistent node in a new state. Setter and field builders can also restore mutable JVM instances. Each stored revision remains an immutable snapshot.

---

# 5. Global object identity

## 5.1 ObjectID

Every persistent entity receives a globally unique identity. The preferred size is 128 bits. Possible representations include:

- UUIDv7
- Other UUID variants
- A custom 128-bit format

The encoding remains open. The ObjectID is independent of:

- JVM instance
- Database connection
- Cache level
- Replication node
- Physical storage location
- Current object revision

## 5.2 Identity and revision

Logical identity and state must be managed separately. For example:

```text
ObjectID = 019A...7F2C

Revision R1:
    name = "Alice"

Revision R2:
    name = "Alicia"
```

Both revisions represent the same entity. The persistence infrastructure can manage the revision entirely outside the domain object.

## 5.3 Unchanged object states

Unchanged objects should retain their existing state or version ID. A commit need only create versions for objects whose states change. Separate identity and metadata management can support this.

One possible structure is:

```text
ObjectID
    └── RevisionID
          ├── SchemaVersion
          ├── ContentHash
          └── SerializedPayload
```

An object history associates multiple revisions with the same ObjectID. The precise relationship between commit ID, RevisionID, and ContentHash remains to be defined. A ContentHash can identify identical content, while logical identity still requires separate management.

---

# 6. Identity-preserving updates

## 6.1 Goal

An explicit graph update should preserve the identities of corresponding persistent nodes. For example:

```kotlin
database.update(customerId) { old ->
    old.copy(
        name = "Alicia",
        address = old.address.copy(
            city = "Hamburg"
        )
    )
}
```

If `Customer` and `Address` are both entities, each should keep its ObjectID. If `Address` is a value object, the update replaces the embedded value. The database must use the schema to distinguish these cases.

## 6.2 The underlying problem

Kotlin’s `copy()` creates a new JVM instance. JVM reference identity alone therefore cannot preserve persistent identity across updates. Structural equality is also insufficient: two objects with equal values may represent distinct entities.

## 6.3 Assigning identities with identity maps

One possible implementation uses an identity table scoped to a transaction or session. For example:

```kotlin
class IdentityContext {
    private val identities =
        IdentityHashMap<Any, ObjectId>()

    fun bind(instance: Any, id: ObjectId) {
        identities[instance] = id
    }

    fun identityOf(instance: Any): ObjectId? =
        identities[instance]
}
```

An `IdentityHashMap` is important because Kotlin data classes normally implement value-based `equals()` and `hashCode()`.

Advantages include:

- Domain classes need no modification.
- No special interfaces are required.
- The implementation is straightforward.
- Classes that cannot be instrumented are supported.

Limitations include:

- `copy()` does not automatically transfer identity.
- Identity information is scoped to the context.
- Identities must be transferred separately when objects cross process boundaries.
- Lazy loading requires additional mechanisms.

## 6.4 Bytecode enhancement

Bytecode enhancement could supplement or replace an external identity map. Persistent classes could receive additional infrastructure fields:

```kotlin
// Conceptual representation
internal var __objectId: ObjectId?
internal var __baseRevision: Revision?
```

These fields should:

- Remain outside the domain model
- Be excluded from payload serialization
- Preserve ordinary Kotlin value semantics wherever possible
- Remain as unobtrusive as possible for application developers

An enhancer could extend the generated `copy()` implementation of Kotlin data classes to transfer the ObjectID and base revision to the new instance. For example:

```kotlin
val updated = customer.copy(name = "Alicia")
```

Here, `updated` would be a new immutable JVM instance with the same persistent ObjectID. Two independent copies of the same original can represent competing states of that entity. Transferring identity therefore still requires conflict control.

## 6.5 Hybrid approach

A combination of mechanisms appeared particularly promising:

| Mechanism | Responsibility |
|---|---|
| Instrumented ObjectID | Preserve identity across object copies |
| Instrumented base revision | Associate the copy with its original version |
| Identity map | Manage loaded instances |
| Explicit update context | Define transaction and change boundaries |
| Schema registry | Store persistent type and layout information |

The object core should work without enhancement wherever possible. Enhancement would be an optional convenience and optimization.

## 6.6 Copying and creating new entities

The semantics of `copy()` remain open. One proposal is:

- By default, `copy()` preserves persistent identity.
- An explicit operation creates a new entity from a copy.

For example:

```kotlin
val sameEntity = customer.copy(name = "Alicia")

val newEntity = database.asNewEntity(
    customer.copy(name = "Bob")
)
```

This API is a proposal.

---

# 7. Serialization format

## 7.1 Basic requirements

The proposed binary format should support:

- Explicit nullability
- Optimizations for final types
- Polymorphic types
- Embedded value types
- Internal and external references
- Signed and unsigned integers
- Multiple integer widths
- Floating-point types
- Multiple string encodings
- Extensible application-defined types

The proposed string encodings are:

- UTF-8
- UTF-16
- UTF-32

Where possible, the schema should select the encoding so individual values can omit redundant encoding information.

## 7.2 Metadata-free payloads

The format should avoid repeating property names, class names, and other type information in each serialized object. An external schema registry defines the binary layout. For example:

```kotlin
data class Customer(
    val name: String,
    val age: UInt,
    val manager: Customer?
)
```

One possible physical representation is:

```text
Null-Bitmap
UTF-8-Length + UTF-8-Bytes
Unsigned-VarInt
External-ObjectID (if non-null)
```

Separate metadata associates the stored object revision with its schema version.

## 7.3 Type-specific optimizations

### Final types

A statically known final type needs no dynamic type tag.

### Polymorphic types

A polymorphic property needs a compact identifier for its concrete type.

### Value types

Value types are serialized inline without an ObjectID of their own.

### Reference types

Objects with identity are represented by references or by explicitly defined internal node tables.

## 7.4 Canonical representation

Deterministic serialization, as close to canonical as practical, is desirable. Equal logical states under the same schema version should produce identical bytes.

This requires rules for:

- Property order
- Order of elements in unordered collections
- String normalization
- Floating-point special values
- NaN representations
- Null encoding
- Reference encoding
- Handling of polymorphic types

Canonical serialization can simplify content hashing, deduplication, and replication. Object identities still need explicit management.

---

# 8. Schema registry and metamodel

## 8.1 Design

The database has its own persistent, versioned metamodel tailored to Kotlin and Java class structures. It is independent of the classes’ current runtime representation.

## 8.2 Type definitions

A conceptual type definition is:

```text
TypeDefinition
    typeId
    logicalName
    typeVersion
    superclass
    properties[]
    serializationLayout
```

A property definition is:

```text
PropertyDefinition
    propertyId
    name
    type
    nullable
    embedded
    defaultValue
```

Additional metadata might include:

- Finality
- Polymorphism
- Generic type information
- Collection types
- Mutability
- Reference semantics
- Constructor information
- Kotlin-specific nullability
- Value-class characteristics

## 8.3 Stable property IDs

Properties should have stable identities wherever possible. This supports changes to the class model such as:

- Renaming
- Addition
- Removal
- Type changes
- Serialization changes
- Migration between embedded and referenced objects

Renaming a property need not change the binary layout.

## 8.4 Logical and physical schemas

Two levels should be distinguished:

1. Logical schema version
2. Physical layout version

They can evolve independently. Old object versions must remain interpretable after the current Kotlin or Java classes change. Possible strategies include:

- Lazy migration on read
- Migration on the next update
- Explicit background migration
- Ongoing support for older layouts

---

# 9. Functional secondary indexes

## 9.1 Design

Secondary indexes should extend beyond declarative property paths. Functions compute one or more index keys from an object. For example:

```kotlin
index<Customer, String>("customer-name") {
    it.name.lowercase()
}
```

A composite key could be defined as follows:

```kotlin
index<Customer, Pair<String, UInt>>("customer-key") {
    it.name.lowercase() to it.age
}
```

This supports:

- Computed keys
- Normalized strings
- Composite keys
- Nested properties
- Application-defined indexing logic

## 9.2 Persisting index functions

The system should support durable storage of index functions. Several approaches have been discussed.

### Serialized JVM lambdas (deferred for future development)

This is technically possible in some cases but raises concerns about:

- Compiler dependence
- Class compatibility
- Compatibility across versions
- Dependencies
- Security
- Determinism

Java lambda serializability alone therefore gives insufficient assurance that a function is suitable for long-term database storage.

### Versioned JVM code artifacts (deferred for future development)

Functions could be stored as JVM bytecode together with metadata. This would require:

- A unique function identity
- A version identifier
- A code hash
- Defined dependencies
- Controlled execution

### Persistent expression tree (deferred)

An alternative representation is:

```text
lowercase(
    property(Customer, "name")
)
```

Advantages include:

- Portability
- Validation
- Simpler versioning
- Opportunities for optimization and compilation


## 9.3 Requirements for index functions

Wherever possible, index functions should be:

- Deterministic
- Free of side effects
- Reproducible
- Stable across versions
- Executable under controlled conditions

Results must avoid uncontrolled dependencies on the time of day, random numbers, external services, or mutable global state.

## 9.4 Index versioning

Changing the index function creates a new index definition or version. Existing index data may require rebuilding. Where possible, building a new index should proceed while the system is in use.

## 9.5 Atomic index updates

Changes to objects and their affected secondary indexes must be published consistently. In particular, readers must never be left with a persistently visible intermediate state in which an object and its indexes represent different revisions.

---

# 10. Optimistic concurrency control

## 10.1 Design

The database should support optimistic concurrency without requiring explicit version fields in domain classes. It detects changes by comparing properties across three states:

1. The state originally read
2. The new state produced locally
3. The currently persisted state

**Deferred to store-external change detection.** Application code can edit a mutable instance in place after reading it. Repeated reads in the same session can return that same instance, so it cannot also serve as the original state for comparison. When implementing change detection, revisit how to compare the edited graph with the exact revision originally read and decide which nodes need new revisions in their existing histories.

## 10.2 Object-level conflicts

A simple strategy treats every concurrent change to the same entity as a conflict. It is robust and relatively straightforward to implement.

## 10.3 Property-level conflicts

A more advanced strategy allows independent changes to merge. For example:

```text
Original:
    name = "Alice"
    age  = 30

Transaction A:
    name = "Alicia"
    age  = 30

Transaction B:
    name = "Alice"
    age  = 31
```

The two transactions change different properties. A three-way comparison could merge them into:

```text
name = "Alicia"
age  = 31
```

Even disjoint changes may form a combination that the domain forbids. Invariants spanning multiple properties or objects require separate consideration.

## 10.4 The ABA problem

Even a comparison of all values can miss an intervening change when an object returns to its original value. If such changes matter, the system must take an internal revision or a commit record into account. The domain model can remain free of explicit version fields.

## 10.5 Atomic validation

Conflict checking and commit must be coordinated atomically. Otherwise, two transactions could validate the same initial state and subsequently overwrite one another’s changes. The strategy depends on the guarantees of the storage backend.

---

# 11. ChangeSets

## 11.1 Design

An explicit, machine-readable ChangeSet should represent changes. A conceptual model is:

```kotlin
data class ObjectChange(
    val objectId: ObjectId,
    val baseRevision: Revision,
    val changes: List<PropertyChange>
)

data class PropertyChange(
    val propertyId: PropertyId,
    val oldValue: Value,
    val newValue: Value
)
```

The model describes the logical information. Its physical serialization format remains open.

## 11.2 Uses of ChangeSets

ChangeSets can support:

- Optimistic concurrency
- Three-way merges
- Secondary index updates
- Replication
- Cache updates
- Auditing
- Reconstruction of historical changes

## 11.3 Full states and changes

Other persisted representations can coexist with ChangeSets. The complete current state of an object must be efficiently retrievable. One possible architecture combines:

- Complete object states
- Versioned object metadata
- A transactional commit log
- Incremental ChangeSets

Retention of historical states and ChangeSets remains open.

## 11.4 Commit identity

Each committed change or transaction should have a unique identity. This allows replication events to be transmitted repeatedly and applied only once. Reliable replication must also account for ordering, dependencies, and base revisions.

---

# 12. Bytecode enhancement

## 12.1 Goals

Bytecode enhancement should make it possible to add persistence features to domain classes without modifying their source. Possible features include:

- An ObjectID field
- A base revision
- Identity-preserving `copy()` operations
- Lazy loading
- Optimized property access
- Serializer support

## 12.2 Implementation options

### Build-time enhancement

Class files are transformed after Kotlin or Java compilation. Candidate libraries include:

- ASM
- Byte Buddy

Advantages include:

- Transformation before classes are used
- No runtime agent required
- Good control over the generated classes

### Java agent

An agent transforms classes as they load. Advantages include:

- The build process can remain unchanged.
- Classes loaded at runtime can be instrumented.

Constraints include:

- Instrumentation must take place early enough.
- Later retransformation permits only limited structural changes to a class.
- The implementation must account for class loaders and the JVM module system.

### Kotlin compiler plugin

A plugin could account for Kotlin-specific semantics particularly well. Drawbacks include:

- Tighter coupling to Kotlin compiler versions
- No automatic coverage of arbitrary Java classes

## 12.3 Kotlin data classes

The investigation should cover:

- `copy()`
- `copy$default()`
- `componentN()`
- `equals()`
- `hashCode()`
- `toString()`
- Primary constructors
- Final backing fields
- Generated getters
- Direct field access

Kotlin’s generated `copy()` does not automatically transfer an additional ObjectID field. Identity transfer would need an explicit implementation.

## 12.4 Semantic compatibility

Enhancement should preserve ordinary Kotlin value semantics wherever possible. In particular, infrastructure identity fields should stay out of generated `equals()` and `hashCode()` implementations. The database manages persistent identity independently of the domain class’s definition of equality.

---

# 13. Lazy loading

## 13.1 Goal

It should be possible to defer resolving a persistent object reference until it is needed, ideally without special wrapper types in the domain model. For example:

```kotlin
data class Customer(
    val name: String,
    val manager: Customer?
)
```

Here, `manager` could represent a lazily loaded persistent reference.

## 13.2 Technical difficulties

Kotlin classes are final by default. Data classes also normally have final properties and getters. This limits the usefulness of conventional proxy subclasses. Bytecode enhancement could instrument property access directly.

The design must account for:

- Final fields
- Constructor initialization
- Direct field access
- Kotlin-generated methods
- Reflection
- Serialization
- `equals()` and `hashCode()`
- `toString()`
- `copy()`

In particular, `null` cannot serve as a placeholder for an uninitialized lazy value when the declared Kotlin property is non-nullable.

## 13.3 Transparency and I/O

With lazy loading, a simple property access could trigger database or network I/O. This can substantially affect latency, failure behavior, and threading. Lazy loading should be transparent at the point of access while giving applications explicit control over runtime behavior.

Open issues include:

- Lazy loading after a session has closed
- Behavior on network failure
- Support for asynchronous access
- Lazy loading within `equals()` or `toString()`
- Prefetching
- Batch resolution of references

---

# 14. Distributed architecture

## 14.1 Goal

The database should eventually be able to operate across multiple processes and machines. A global ObjectID allows references to identify the same entity wherever it is stored.

## 14.2 Shared core

The primary database, replicas, persistent caches, and in-memory caches should share the same core implementation wherever possible. Their main differences concern:

- Authority over changes
- Persistence configuration
- How much data each holds
- Replication strategy
- Cache eviction
- Synchronization behavior

## 14.3 Possible node roles

| Role | Function |
|---|---|
| Primary | Authoritative state and commit log |
| Replica | Full or partial replica |
| Persistent cache | Durable local cache |
| Memory cache | Volatile cache |
| Offline node | Local work with later synchronization |

## 14.4 Multi-level caches

One possible topology is:

```text
Primary Database
        |
        v
Regional Replica
        |
        +----------------+
        |                |
        v                v
Application Cache A  Application Cache B
        |
        v
Session Cache
```

Changes should be able to propagate through multiple levels while preserving object identity.

## 14.5 Replication model

A transactional change log could provide the basis for replication. Conceptually, a replication event contains:

- Commit ID
- ObjectID
- Base revision
- New revision
- ChangeSet or full state
- Schema and index versions, where applicable

The system must be able to apply events idempotently.

## 14.6 Consistency

A single writer or single authority per object or shard appears simplest initially. Only the authoritative node can confirm that a change has committed. Replicas and caches can update asynchronously.

Multi-writer replication would be a later extension. It requires additional mechanisms for:

- Conflict detection
- Merge strategies
- Causal dependencies
- Transaction boundaries
- Consensus protocols, if needed

Global ObjectIDs alone cannot guarantee distributed consistency.

## 14.7 Transferring objects between JVM processes

With an external identity map, the ObjectID must travel alongside the object representation. With instrumented classes, infrastructure fields may carry the ObjectID. In either case, the network protocol must transmit identity explicitly and unambiguously. Persistence semantics must work even when nodes do not share the same instrumented JVM classes.

---

# 15. Content hashing and versioning

An approach discussed earlier would also identify object versions by content hashes. For example, a 128-bit identifier could use a cryptographic hash truncated to 128 bits.

The design distinguishes:

- Randomly generated or time-based ObjectIDs
- Content-derived hashes
- Revision identifiers
- Commit IDs

A content hash can efficiently detect a change in canonically serialized state. For security-sensitive use or long-term storage where collisions are critical, the hash algorithm, hash length, and collision-handling strategy require careful selection. A 256-bit hash may be preferable where strong collision resistance is required.

Unchanged objects should retain their existing VersionID. A changed object receives a new revision. Separate metadata associates multiple revisions with one logical object history.

---

# 16. Transaction architecture

The database needs its own transaction layer above the storage engine. Its responsibilities include:

1. Managing loaded object states
2. Managing ObjectIDs
3. Preserving identity across updates
4. Detecting structural changes
5. Checking for conflicts
6. Optionally merging properties
7. Updating secondary indexes
8. Generating ChangeSets
9. Committing atomically
10. Publishing replication events

A transaction can change several entities as one atomic unit. In particular, it must account for invariants that span objects. Property-level merging alone cannot guarantee full serializability.

---

# 17. Proposed module structure

The following structure is a proposal. The implementation may adopt a different organization. For the current Gradle modules, see the [module list](README.md#modules).

```text
objectdb/
├── objectdb-core/
│   ├── ObjectId
│   ├── Revision
│   ├── IdentityContext
│   └── ObjectModel
│
├── objectdb-schema/
│   ├── TypeDefinition
│   ├── PropertyDefinition
│   ├── SchemaRegistry
│   └── SchemaMigration
│
├── objectdb-serialization/
│   ├── BinaryEncoder
│   ├── BinaryDecoder
│   ├── ValueTypeCodec
│   └── ReferenceCodec
│
├── objectdb-storage-api/
│   ├── KeyValueStore
│   ├── StorageTransaction
│   └── StorageSnapshot
│
├── objectdb-storage-mvstore/
│   └── MVStoreBackend
│
├── objectdb-transactions/
│   ├── ObjectTransaction
│   ├── ChangeSet
│   ├── ConflictDetector
│   └── MergeEngine
│
├── objectdb-index/
│   ├── IndexDefinition
│   ├── IndexFunction
│   ├── IndexStore
│   └── IndexBuilder
│
├── objectdb-enhancer/
│   ├── ClassEnhancer
│   ├── IdentityEnhancer
│   └── LazyReferenceEnhancer
│
├── objectdb-replication/
│   ├── CommitLog
│   ├── ReplicationProtocol
│   └── ReplicationManager
│
├── objectdb-cache/
│   ├── ObjectCache
│   ├── CachePolicy
│   └── CacheSynchronization
│
└── objectdb-benchmarks/
    ├── SerializationBenchmarks
    ├── StorageBenchmarks
    ├── TransactionBenchmarks
    └── ConcurrencyBenchmarks
```

Modules should be separated only where clear dependencies and distinct responsibilities justify the split.

---

# 18. Benchmark strategy

A dedicated benchmark suite should investigate the following scenarios.

## 18.1 Storage

- Random key lookups
- Sequential scans
- Individual inserts
- Batch inserts
- Updates
- Deletes
- Different payload sizes

## 18.2 Concurrency

Example thread counts:

```text
1, 2, 4, 8, 16, 32 threads
```

Scenarios include:

- Read-only workloads
- Write-only workloads
- Mixed reads and writes
- Writes to independent objects
- Write conflicts on the same objects
- Long-running read transactions
- Long-running write transactions

## 18.3 Transactions

Example transaction sizes:

```text
1, 10, 100, 1000 operations
```

Measurements should include:

- Transactions per second
- Operations per second
- p50 latency
- p95 latency
- p99 latency
- Lock wait times
- Conflicts
- Retries
- Memory consumption
- Garbage collection overhead

## 18.4 Serialization

Useful comparisons might include established serialization formats and frameworks such as:

- Java Serialization
- Kotlinx Serialization
- CBOR
- Protocol Buffers

Comparability depends on the features and schema assumptions used in each case.

## 18.5 Methodology

Benchmarks should:

- Use current versions.
- Account for JVM warmup.
- Run repeatedly.
- Configure comparable persistence guarantees.
- Document heap and cache sizes.
- Distinguish cold-cache and warm-cache runs.
- Be reproducible.

---

# 19. Key architectural risks

## 19.1 Identity assignment

Structural equality is insufficient to reconstruct persistent object identity reliably. Particularly difficult cases include:

- Lists whose elements have moved
- Duplicate values
- Multiple references to one object
- Cyclic graphs
- Concurrent, independent copies

Identity transfer requires an unambiguous mechanism.

## 19.2 Bytecode enhancement

Sources of risk include:

- Kotlin compiler versions
- JVM verification
- Generated methods
- Final fields
- Reflection
- Class loaders
- The Java module system
- Instrumentation of third-party libraries

The core should remain testable without enhancement.

## 19.3 Lazy loading

Network access hidden behind property getters can make runtime costs difficult to understand. Lazy loading must therefore be controllable and observable.

## 19.4 Schema evolution

Old data must remain interpretable after the class model changes. Long-term dependence on current JVM class names or on serialized lambda implementations would be problematic.

## 19.5 Distributed consistency

Multi-level caches and asynchronous replication require clear guarantees. In particular, the design must specify when a write counts as successful and which states a reader may observe.

## 19.6 Persisted executable functions

Index functions require controls for versioning, security, determinism, and dependencies. Unrestricted execution of arbitrary JVM bytecode would present problems for a general-purpose database.

---

# 20. Proposed development phases

## Phase 1. Minimal local object core

The goal is a working local object store with an explicit transaction API. The scope includes:

- ObjectID
- Schema registry
- Binary serialization
- Entities and value objects
- Persistence through MVStore
- Identity map
- Explicit updates
- Simple revisions

Features that can wait include:

- Bytecode enhancement
- Distributed replication
- Persisted JVM code
- Transparent lazy references

## Phase 2. Identity-preserving graph updates

The goal is correct handling of immutable object graphs. The scope includes:

- Identity assignment
- Structural comparison
- Collection handling
- Shared references
- Cyclic graphs
- ChangeSets
- Optimistic concurrency

## Phase 3. Functional secondary indexes

The goal is to compute and maintain indexes durably. The scope includes:

- Index definitions
- Versioned functions
- Index storage
- Atomic index updates
- Index rebuilding
- Query API

## Phase 4. Bytecode enhancement

The goal is to manage persistent identity transparently. The scope includes:

- ObjectID fields
- Base revision
- Instrumented `copy()` methods
- Build-time enhancement
- Tests for Kotlin and Java classes

Lazy loading should be developed and tested separately.

## Phase 5. Replication and caching

The goal is to synchronize multiple instances of the same object core. The scope includes:

- Commit log
- Replication protocol
- Full and partial replicas
- Persistent caches
- In-memory caches
- Multi-level propagation
- Recovery after disconnection

## Phase 6. Extended distribution

Possible later features include:

- Offline changes
- Multi-writer replication
- Conflict resolution across nodes
- Sharding
- Distributed transactions
- More advanced consistency models

---

# 21. Open design decisions

The following questions should be addressed before implementation.

### Identity

1. Which specific 128-bit ObjectID format should be used?
2. Does `copy()` always carry over the ObjectID?
3. How does an application explicitly create a new entity from a copy?
4. How are identities preserved in collections and graph transformations?

### Serialization

5. How is the binary schema encoded?
6. How are polymorphic types represented?
7. Which string encoding is the default?
8. How are collections and maps serialized canonically?
9. How are internal references and cycles represented?

### Schema

10. How are stable TypeIDs and PropertyIDs assigned?
11. How are class changes detected?
12. Which migration mechanisms are planned?

### Transactions

13. What isolation is guaranteed?
14. When are automatic property merges permissible?
15. How are invariants across objects protected?
16. How are ContentHash, RevisionID, and commit ID distinguished?

### Indexes

17. Are index functions stored as JVM code, expression trees, or both?
18. How is their execution controlled?
19. How are index versions migrated?

### Enhancement

20. Should enhancement use a build-time step, a Java agent, or a compiler plugin?
21. How are Kotlin-generated methods handled?
22. How is lazy loading implemented for final properties?

### Distribution

23. What authority model should be used?
24. Which consistency guarantees do caches provide?
25. How do changes propagate across multiple levels?
26. Which offline and multi-writer features are needed?

---

# 22. Guidance for Codex

This document describes an architectural goal and the technical approaches discussed so far. **The implementation specification is still incomplete and requires validation.**

The following principles guide further development:

1. Distinguish binding requirements from proposed solutions.
2. Keep open architectural questions explicit until a decision is made.
3. Design the storage core independently of the concrete engine.
4. Keep persistent object identity independent of JVM reference identity and value equality.
5. Treat immutable objects as the primary programming model.
6. Consistently enforce the distinction between entities and value objects.
7. Manage schemas and payloads separately.
8. Specify and test transaction guarantees explicitly.
9. Initially treat bytecode enhancement as an optional layer.
10. Build replication on a clearly defined commit and change model.
11. Test performance assumptions with reproducible benchmarks.
12. Before making an architectural decision, present the alternatives, their benefits and drawbacks, and their implications for future extensions.

## Recommended first step

Before implementation, prepare a technical specification for the minimal object core. It should cover at least:

- Definitions of ObjectID, RevisionID, and ContentHash
- A minimal schema metamodel
- Criteria for distinguishing entities from value objects
- A binary format for primitives and references
- An identity map design
- Update and transaction semantics
- A minimal storage interface
- An MVStore-based persistence prototype
- Test cases for identity preservation and concurrent updates

The initial goal is a small prototype whose correctness can be demonstrated and whose performance can be benchmarked.

The definitions of identities, revisions, and transaction events should already account for the eventual distributed architecture. The first development phase only needs to implement the local core.
