# Transparent lazy reference loading

Allow selected persistent references to load on first property access while keeping domain declarations such as `val manager: Customer`. The first implementation targets opt-in, read-only, single-valued properties. The primary constructor remains the source of the reflected layout and the normal construction entry point.

## Configuration

Expose named operations on `PropertyLayoutBuilder`.

```kotlin
fun inlineValue()
fun hardReference(lazy: Boolean = false)
fun softReference(lazy: Boolean = false)
fun lazyResolution(enabled: Boolean = true)
```

| Operation | Stored representation | Read behavior |
| --- | --- | --- |
| `inlineValue()` | Inline target payload | Decode with the owner |
| `hardReference()` | Exact target revision ID, retaining the revision | Fetch with the owner |
| `hardReference(lazy = true)` | Exact target revision ID, retaining the revision | Fetch on first access |
| `softReference()` | Target history ID, without retention | Select and fetch the latest visible revision with the owner |
| `softReference(lazy = true)` | Target history ID, without retention | Select the latest visible revision with the owner and fetch that revision on first access |

`lazyResolution()` opts into laziness when the storage kind is already inferred or inherited from a stored layout. Validate the final binding at registry build time and report the owning class and property when the edge is inline, transient, or unsupported by the builder or enhancer.

### Schema decision

Persist the reference kind in the schema because it determines the encoded ID and retention behavior. Keep `lazy` out of the persisted schema. Declare it in the application's registry configuration, which is reapplied on startup, and carry it on the runtime property binding. Toggling it requires no schema migration or new layout revision. Readers configured for eager resolution, including readers without bytecode enhancement, can open the same store.

For soft references, both modes select the latest visible revision during owner decoding. Lazy mode defers the target record fetch. If selection on first access is added later, give it a separate policy because it can change which revision the caller observes.

`TypeRefLayoutBuilder` already exposes the three named storage operations. Keep `kind(...)` and `argumentTypeKind(...)` during migration, and preserve existing no-argument calls. Use `type { argument(0) { hardReference() } }` for nested storage rules. Use `lazyResolution()` on an inline `List` or `Set` property with reference elements. The sequence codec retains the element tokens and supplies a lazy collection to the constructor. List length is available without fetching targets. Set operations may resolve the full set to preserve equality and duplicate elimination. Nested content beyond these property collections needs a separate policy.

## Decoding and construction

1. Today [TypeRefCodec](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/TypeRefCodec.kt) reads and resolves reference IDs. At an opted-in property, consume the existing wire token but defer target record decoding. Capture the selected revision ID and the expected codec argument, including generic arguments. For a soft reference, retain the original history ID as well for writing.
2. [DefaultClassValueCodec](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/impl/DefaultClassValueCodec.kt) supplies decoded values to the builder. Add an explicit deferred representation at this boundary. Preserve the distinction between a stored null and a deferred non-null value.
3. The [value constructor builder](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/impl/ValueConstructorObjectBuilder.kt) calls the primary constructor with `callBy`. The normal path continues to do so. For an enhanced class with deferred properties, select a generated hydration entry point through an enhancer descriptor. It accepts ordinary values and deferred slots and initializes the instance with both.
4. On first access, resolve through [ObjectRecordReader.loadReference](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/ObjectRecordReader.kt) with the original session and partition. Reuse its stored-type and generic-argument checks and memoize the resolved value in the slot.

A concrete final constructor parameter requires an assignable object. A reference ID or loader cannot serve as that argument, and passing null changes what constructor checks and initialization code observe. A generated hydration constructor must preserve supported superclass initialization, defaults, and invariants. Start with classes whose initialization can be supported safely. Resolve an edge eagerly if initialization requires the target, or reject the lazy binding with a diagnostic if that initialization pattern is unsupported. An explicit `Ref<T>` or an assignable interface proxy can preserve ordinary constructor invocation when the domain API permits those choices.

## Enhancement and reflected layout

Use the JDK's [Class-File API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/classfile/ClassFile.html) for the enhancer. Hardgraph builds with JDK 25, and the API supports instruction rewriting, adding synthetic members, generating stack maps, and verifying the result. A class-file transform works on compiled project classes and prebuilt models. Binding and hydration still depend on Hardgraph supporting the model's construction strategy.

### Enhancement and activation

1. **Prepare eligible properties before class definition.** Use a build-time manifest listing binary class names and eligible properties, for example `com.example.Customer#manager`. A Gradle task reads the class files without loading the models, transforms compiled project output or produces an enhanced copy of a prebuilt model JAR, and makes the enhanced output available on the runtime classpath. A binary-retained annotation on models the application owns could supply the same input.
2. **Activate laziness at registry build time.** A binding such as `hardReference(lazy = true)` opts into lazy hydration. Verify that the actual loaded class exposes a compatible enhancement descriptor covering that property. Report the class and property if the descriptor is missing or incompatible, including when the original JAR was loaded. Eager bindings can use the ordinary construction path on enhanced classes.

The startup agent uses the same manifest and transform as build-time enhancement. Its `premain` transformer selects classes by their incoming name and defining code source, independently of registry initialization. Classes defined before installation need ahead-of-time enhancement because standard JVM retransformation cannot add fields or constructors.

### Reflected declarations

Preserve the class name, Kotlin metadata, annotations, primary constructor signature and default machinery, property names and types, getter signatures, and backing-field descriptors and modifiers. Add a synthetic hydration constructor and private synthetic storage for deferred slots. Discover these through the enhancer descriptor and continue deriving the schema from the original declarations. [ClassLayout](core/src/main/kotlin/net/codesup/hardgraph/core/meta/ClassLayout.kt) binds reflected properties, and [PropertyLayoutBuilder](core/src/main/kotlin/net/codesup/hardgraph/core/meta/PropertyLayoutBuilder.kt) uses the primary constructor and backing field in default detection.

Keep the original backing field final and cache the resolved target in the slot. Route getters and direct bytecode reads of lazy fields through the same resolution path. Cover generated data-class methods wherever they read the field directly, including `componentN`, `copy$default`, `equals`, `hashCode`, and `toString`. These operations can trigger I/O. Start with properties whose reads can be intercepted, excluding fields exposed for direct access by uninstrumented callers.

Raw Java `Field.get` and field-based serializers bypass accessor instrumentation and can observe the backing field's placeholder. Java reflection can also enumerate synthetic members. The intended compatibility is the Hardgraph schema and Kotlin declaration surface. If identical Java member enumeration becomes a requirement, external state and a hydration mechanism using existing members would need a separate design.

## Session identity and writes

- Bind deferred slots to the owning read session. Return a specific failure for unresolved access after session close, commit, or rollback.
- Require retained read identity for lazy hydration. Internal read contexts without retained identity, such as index backfill, decode eagerly. [SessionReadCache](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/SessionReadCache.kt) normally scopes identity to the graph read and can retain instances across reads. If the deferred edge `A → B` is accessed after `A` finishes construction, a back-reference `B → A` should return the same `A` instance. Construction-time access can still encounter a cycle.
- Give the writer a way to reuse the stored reference token for an untouched slot without calling the getter. Preserve exact revision IDs for hard references and history IDs for soft references, along with existing validation, retention, and index semantics. Operations that actually use target data may materialize the reference.
- Follow the originating session's threading contract. Memoize successful loads and detect reentrant resolution of the same slot. Any failure while resolving an unresolved slot marks the originating transaction rollback-only, even if the caller catches the exception. After session close, a materialized slot still returns its value. An unresolved slot fails explicitly.
- Prefetch, batch loading, async access, mutable properties, and other nested lazy slots are follow-up design topics.

## Load and store integration points

Keep the enhancer in separate build tooling. Scope the implementation to direct references and inline lists and sets of references handled by the default class codec. Existing load, find, and scan entry points get the behavior through their normal decode path. Public load and store APIs, persisted layouts, record bytes, and backend reference accounting keep their current contracts.

| Integration point | Responsibility |
| --- | --- |
| Registry and runtime property binding | Validate enhancement and attach the lazy policy when binding current and stored layouts. Historical, inherited, and aliased fields can be rebuilt from stored descriptors, so propagate the policy when resolving those fields as well as when building a new property layout. |
| `DefaultClassValueCodec.decodeProperty` and `TypeRefCodec` | Bind the declared type normally and request a deferred slot for eligible edges. Keep null handling and token parsing in the reference codec. Both `decode` and `decodeInto` use this property hook. Check the actual receiving builder before supplying a deferred value. |
| Object builder | Consume deferred slots through the enhancement descriptor and hydration constructor. Ordinary construction continues through the existing builder path. |
| Deferred slot, record reader, and session | Use the existing `loadReference` path with the original session, partition, selected revision, and expected codec argument. Check session lifetime and retain read identity across the initial read and subsequent property access. Missing target records and type mismatches can surface on access. Failure to select a visible soft-reference revision still surfaces during owner decoding. |
| `DefaultClassValueCodec.encodeProperty` and reference writer | Inspect the slot before calling the getter. Reuse an untouched token only when the destination can validate it under the existing type and reference rules. Emit hard references through `CodecContext.writeHardReference` to record outgoing edges, and emit the original history UUID for soft references. |

Follow stable property identity across historical layouts and renames when applying the runtime opt-in. Defer only when the historical edge is a supported reference and the receiving builder can hydrate it. Other historical bindings use their ordinary decoding path.

[ObjectRecordWriter.storeOrReferenceChecked](core/src/main/kotlin/net/codesup/hardgraph/core/codecs/ObjectRecordWriter.kt) can store a target when it is absent from the destination. Initially, reuse tokens only when writing back to the originating store and partition and the destination passes the existing validation. Otherwise, materialize the target and use the ordinary encoding path. If that fallback needs an unresolved slot after its source session has closed, fail with the same session-closed error as a property read. Index extractors receive the live owner and can trigger loading if they traverse a lazy property, even when reference encoding itself reuses the token.

## First implementation milestone

Start with final Kotlin data classes whose primary constructor bytecode the enhancer can verify. Reject a lazy opt-in if initialization reads, validates, or exposes the deferred property before its slot is ready. Define the manifest syntax and enhancement descriptor format during implementation.

Build one fixture with a non-nullable reference. Write a record with the unenhanced class, then open it with the enhanced class and lazy resolution enabled. Verify that the owner loads without fetching the target record, the first property access fetches it, and subsequent access reuses the same instance. Compare the stored layouts and reflected primary constructors of both variants, and verify ordinary construction on the enhanced class.

## Verification targets

- Compare stored layouts for enhanced and unenhanced classes. Verify that toggling laziness preserves layout identity and that enhanced classes can read existing records, including through historical layout bindings.
- Check Kotlin reflection, constructor defaults, normal construction, and generated data-class operations.
- Verify no target record fetch during owner decoding, one successful fetch on repeated access, null handling, and a stable selected revision for soft references.
- Cover incompatible or missing targets, access after session close, shared targets, and a deferred cycle that returns to the original instance.
- Verify that saving an untouched lazy edge preserves its stored token and reference semantics without fetching its target.

## Running the build-time enhancer

List one `binary.class.Name#property` per line in `META-INF/lazy-references.txt` in the input class directory or model JAR. A class can appear on multiple lines. Blank lines and lines beginning with `#` are ignored. Give the Gradle task the input and a new output path. An existing explicit `-PlazyManifest=/path/to/manifest` takes precedence. If that path is absent, the tool looks inside the input. If neither location has a manifest, it exits with an error before creating the output.

```sh
./gradlew :core:enhanceLazyReferences \
  -PlazyInput=/path/to/model.jar \
  -PlazyOutput=/path/to/enhanced-model.jar
```

The same tool can run directly with `java tools/LazyReferenceEnhancer.java [manifest] <input> <output>` on JDK 25. Put the enhanced artifact on the application's classpath in place of the input and opt in through the registry DSL.

The current enhancer checks for a straight-line Kotlin data-class constructor that performs compiler-generated parameter null checks and backing-field assignments. Signed and multi-release JARs, JVM nestmates, and custom constructor bodies are outside this implementation's scope. If an older record omits an optional constructor argument, hydration resolves deferred arguments eagerly before calling the primary constructor with Kotlin's default handling.

## Running the startup agent

Build the JAR with `./gradlew :core:lazyReferenceAgent`, then start the program with `-javaagent:/path/to/hardgraph-lazy-reference-agent.jar` before the application main class or `-jar` argument. Keep the original, unenhanced model JAR on the application classpath and put the manifest in its `META-INF/lazy-references.txt`. The agent can also read the manifest from the root of an exploded class directory under the same path. It uses the model's defining code source rather than searching the entire classpath for an arbitrary manifest.

Use `-javaagent:/path/to/hardgraph-lazy-reference-agent.jar=/path/to/manifest` to supply an explicit manifest. If that file is absent, the agent checks each class origin for its own manifest. Missing or unreadable manifests produce a warning and leave that origin's classes unchanged. A compatible class previously enhanced at build time is left as supplied. Registry-time lazy activation and validation work the same way with either enhancement path.

## Logging

Hardgraph uses Kotlin Logging with SLF4J. Configure an SLF4J provider in the application to collect logs under `net.codesup.hardgraph`. The startup agent uses that provider when it is visible at startup, with the JVM system logger as a fallback. The standalone source launcher uses the JVM system logger.

| Level | Events |
| --- | --- |
| ERROR | Initialization and enhancement failures, and errors that cause transaction rollback |
| WARN | Startup agent manifest missing for a class origin |
| INFO | Store open and close |
| DEBUG | Session start, commit and rollback, and metadata layout registration and writes |
| TRACE | Record loads and writes, including deferred target fetches |
