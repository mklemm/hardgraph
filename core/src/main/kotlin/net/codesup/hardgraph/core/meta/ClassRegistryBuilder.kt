/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.persistent.contentRoot
import net.codesup.hardgraph.core.meta.persistent.scalarFormat
import net.codesup.hardgraph.core.meta.persistent.slots
import net.codesup.hardgraph.core.meta.persistent.assignWireLayouts
import net.codesup.hardgraph.core.meta.persistent.providerKey
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredClassRegistry
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.IdentityManager
import net.codesup.hardgraph.core.IdentityManagerFactory
import net.codesup.hardgraph.core.codecs.CodecFactory
import net.codesup.hardgraph.core.codecs.OverrideCodecFactory
import net.codesup.hardgraph.core.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.core.codecs.CodecStrategy
import net.codesup.hardgraph.core.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.core.codecs.SimpleCodecAdapterFactory
import net.codesup.hardgraph.core.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.core.codecs.impl.DefaultClassValueCodecStrategy
import net.codesup.hardgraph.core.codecs.impl.JavaFieldObjectBuilderStrategy
import net.codesup.hardgraph.core.codecs.impl.PropertySetterObjectBuilderStrategy
import net.codesup.hardgraph.core.codecs.impl.ReferenceTableIdentityManagerFactory
import net.codesup.hardgraph.core.codecs.impl.ValueConstructorObjectBuilderStrategy
import java.util.*
import kotlin.reflect.KClass
import net.codesup.hardgraph.core.store.BinaryIndexInput
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.IndexProvider

/**
 * Collects class registrations and provider bindings, then builds the runtime registry against
 * an optional stored schema.
 *
 * @property history Stored schema snapshot used for evolution and historical binding, or null to build a fresh model.
 */
class ClassRegistryBuilder(val history: StoredClassRegistry? = null) {

    private val heads = history?.currentLayouts().orEmpty()

    private val classes = mutableMapOf<KClass<*>, ClassLayoutBuilder<*>>()

    private var bootstrapIds = false

    internal fun withBootstrapIds(configure: ClassRegistryBuilder.() -> Unit) {
        bootstrapIds = true
        try {
            configure()
        } finally {
            bootstrapIds = false
        }
    }

    private var explicitModel: Set<KClass<*>>? = null
    private var recordingModel: MutableSet<KClass<*>>? = null

    internal fun registerModel(configure: ClassRegistryBuilder.() -> Unit): Set<KClass<*>> {
        classes.values.forEach { it.restoreProviderSelections() }
        return recordRegistrations(configure).also { explicitModel = it }
    }

    internal fun recordRegistrations(configure: ClassRegistryBuilder.() -> Unit): Set<KClass<*>> {
        val registered = linkedSetOf<KClass<*>>()
        recordingModel = registered
        try {
            configure()
        } finally {
            recordingModel = null
        }
        return registered
    }

    private val transientDefaults = mutableMapOf<ProviderId, () -> Any?>()

    /** Registers a supplier for its exact [id] without selecting a write layout. Register historical versions here on reopen. */
    fun transientDefaultProvider(id: ProviderId, supplier: () -> Any?) {
        require(transientDefaults.putIfAbsent(id, supplier) == null) { "Duplicate transient default provider $id" }
    }

    internal fun resolveTransientDefault(id: ProviderId): () -> Any? =
        requireNotNull(transientDefaults[id]) { "Missing transient default provider $id" }

    internal val indexProviders = mutableMapOf<ProviderId, IndexProvider>()

    /** Registers executable index logic without publishing an index. Extract only reproducible revision-local state. */
    fun <T : Any> indexProvider(id: ProviderId, type: KClass<T>, keyFormat: ProviderId, keys: (T) -> Iterable<IndexKey>) {
        require(indexProviders.putIfAbsent(id, IndexProvider.typed(type, keyFormat, keys)) == null) { "Duplicate index provider $id" }
    }

    /** Binary extractors receive the revision ID, exact stored type and a bounded payload source. */
    fun binaryIndexProvider(id: ProviderId, type: KClass<*>, keyFormat: ProviderId,
                            keys: (BinaryIndexInput) -> Iterable<IndexKey>) {
        require(indexProviders.putIfAbsent(id, IndexProvider.binary(type, keyFormat, keys)) == null) { "Duplicate index provider $id" }
    }

    internal val codecProviders = ProviderTable<CodecFactory<*>>("codec")
    internal val builderProviders = ProviderTable<ObjectBuilderFactory<*>>("object builder")
    private val standardBuilders = mapOf(
        PropertySetterObjectBuilderStrategy.providerId to PropertySetterObjectBuilderStrategy(),
        JavaFieldObjectBuilderStrategy.providerId to JavaFieldObjectBuilderStrategy(),
    )

    init {
        standardBuilders.forEach { (id, strategy) -> builderProvider(id, strategy) }
    }

    internal fun <T : Any> registerBuilderFactory(id: ProviderId, type: KClass<T>, factory: ObjectBuilderFactory<T>) {
        if (!isStandardBuilder(id, type, factory)) builderProvider(id, type) { factory }
    }

    private fun <T : Any> isStandardBuilder(id: ProviderId, type: KClass<T>, factory: ObjectBuilderFactory<T>): Boolean {
        val strategy = standardBuilders[id] ?: return false
        require(strategy.factory(type)::class == factory::class) { "Reserved object builder provider $id" }
        return true
    }

    internal val identityProviders = ProviderTable<IdentityManager<*>>("identity manager")

    /** Makes [create] available under [id] when a layout of [type] selects that codec provider. */
    fun <T : Any> codecProvider(id: ProviderId, type: KClass<T>, create: (KClass<T>) -> CodecFactory<T>) =
        codecProviders.register(id, type, create)

    /** Makes [create] available under [id] when a layout of [type] selects that object builder provider. */
    fun <T : Any> builderProvider(id: ProviderId, type: KClass<T>, create: (KClass<T>) -> ObjectBuilderFactory<T>) =
        builderProviders.register(id, type, create)

    /**
     * Makes both factories available to stored layouts of [type]. Returns the codec and builder
     * IDs in that order. Use this overload at reopen when the schema already selects the IDs.
     */
    fun <T : Any> providers(
        type: KClass<T>, codec: CodecFactory<T>, builder: ObjectBuilderFactory<T>,
    ): Pair<ProviderId, ProviderId> {
        val codecId = requireNotNull(codec.providerId) { "Codec factory for ${type.java.name} requires a provider ID" }
        val builderId = requireNotNull(builder.providerId) { "Object builder factory for ${type.java.name} requires a provider ID" }
        // Check the second registration before installing the first so the pair succeeds together.
        val standard = isStandardBuilder(builderId, type, builder)
        require(standard || builderId !in builderProviders) { "Duplicate object builder provider $builderId" }
        codecProvider(codecId, type) { codec }
        if (!standard) builderProvider(builderId, type) { builder }
        return codecId to builderId
    }

    /** Makes [create] available under [id] when a layout of [type] selects that identity provider. */
    fun <T : Any> identityProvider(id: ProviderId, type: KClass<T>, create: (KClass<T>) -> IdentityManager<T>) =
        identityProviders.register(id, type, create)

    /** A strategy can serve multiple target classes, including historical replacements. */
    fun codecProvider(id: ProviderId, strategy: CodecStrategy) = codecProviders.register(id) { strategy.factory(it) }
    /** Registers [strategy] under [id] so stored layouts can obtain a builder factory for their bound class. */
    fun builderProvider(id: ProviderId, strategy: ObjectBuilderStrategy) = builderProviders.register(id) { strategy.factory(it) }
    /** Registers [factory] under [id] so stored layouts can obtain the selected identity manager. */
    fun identityProvider(id: ProviderId, factory: IdentityManagerFactory) =
        identityProviders.register(id) { factory.identityManager<Any>() }

    internal var identityManagerFactory: IdentityManagerFactory = ReferenceTableIdentityManagerFactory()
    internal var objectBuilderStrategy: ObjectBuilderStrategy = ValueConstructorObjectBuilderStrategy()
    internal var codecStrategy: CodecStrategy = DefaultClassValueCodecStrategy()

    internal fun currentLayoutId(target: TypeRefTarget.History): VersionId {
        classes.values.firstOrNull { it.id.objectId == target.objectId }?.let { return it.id }
        val name = history?.history(target.objectId)?.lastOrNull()?.layout?.className
        return classLayoutBuilder(requireNotNull(name?.let(::availableClass)) { "Unknown class history $target" }).id
    }

    internal fun <T : Any> classLayoutBuilder(kClass: KClass<T>, fixedId: UUID? = null): ClassLayoutBuilder<T> {
        recordingModel?.add(kClass)
        val builder = classes.getOrPut(kClass) {
            heads[kClass.java.name]?.let { ClassLayoutBuilder.fromStored(this, kClass, it) }
                ?: ClassLayoutBuilder(this, VersionId(UUID.randomUUID()), kClass)
        }
        if (fixedId != null) builder.useFixedId(fixedId, bootstrapIds)
        check(builder.kClass == kClass)
        @Suppress("UNCHECKED_CAST")
        return builder as ClassLayoutBuilder<T>
    }

    /** Sets the default identity manager factory and registers its provider ID when present. */
    fun identityManagerFactory(identityManagerFactory: IdentityManagerFactory): ClassRegistryBuilder {
        identityManagerFactory.providerId?.let { identityProvider(it, identityManagerFactory) }
        this.identityManagerFactory = identityManagerFactory
        return this
    }

    /** Sets the default strategy for selecting the builder factory used to reconstruct a class. */
    fun objectBuilderStrategy(objectBuilderStrategy: ObjectBuilderStrategy): ClassRegistryBuilder {
        this.objectBuilderStrategy = objectBuilderStrategy
        return this
    }

    /** Sets the default strategy for selecting a class's codec factory. */
    fun codecStrategy(codecStrategy: CodecStrategy): ClassRegistryBuilder {
        this.codecStrategy = codecStrategy
        return this
    }

    /**
     * Registers [kClass] with hard references as its default storage kind. Supply [fixedId] to specify the
     * layout history ID.
     */
    fun <T : Any> referenceClass(kClass: KClass<T>, fixedId:UUID? = null, block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        classLayoutBuilder(kClass, fixedId).kind(TypeKind.ReferenceType).apply(block)

    /** Registers [T] as a reference class and applies [block] to its layout builder. */
    inline fun <reified T : Any> referenceClass(fixedId: UUID? = null, noinline block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        referenceClass(T::class, fixedId, block)

    /** Registers each class with hard references as its default and applies [block] to each layout. */
    fun referenceClasses(vararg kClasses: KClass<*>, block: ClassLayoutBuilder<*>.() -> Unit = {}): Unit {
        kClasses.forEach { kClass -> referenceClass(kClass, null, block) }
    }

    /** Registers [kClass] for inline storage. Supply [fixedId] to specify the layout history ID. */
    fun <T : Any> valueClass(kClass: KClass<T>, fixedId: UUID? = null, block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        classLayoutBuilder(kClass, fixedId).kind(TypeKind.ValueType).apply(block)

    /** Registers [T] as an inline value and applies [block] to its layout builder. */
    inline fun <reified T : Any> valueClass(fixedId: UUID? = null, noinline block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        valueClass(T::class, fixedId, block)

    /** Registers each class for inline storage and applies [block] to each layout. */
    fun valueClasses(vararg kClasses: KClass<*>, block: ClassLayoutBuilder<*>.() -> Unit = {}) {
        kClasses.forEach { kClass ->
            val cls = kClass as KClass<Any>
            valueClass(kClass, null, block)
        }
    }

    /** Registers the scalar formats in [block] and uses each class's current scalar codec for inline values. */
    fun simpleValueClasses(block: SimpleCodecRegistry.() -> Unit) {
        registerSimpleCodecs(block, TypeKind.ValueType)
    }

    /** Register raw wire overrides without selecting a class for writing. */
    fun <T : Any> rawCodecProvider(
        id: ProviderId, type: KClass<T>, encoder: Encoder<T>? = null, decoder: Decoder<T>? = null,
    ) {
        require(encoder != null || decoder != null) { "Supply an encoder or decoder for $id" }
        codecProvider(id, type) {
            OverrideCodecFactory(codecStrategy.factory(it), encoder, decoder, PayloadEncoding.Codec(id.name, id.version))
        }
    }

    /** Register historical scalar formats for reading without selecting a current write layout. */
    fun simpleCodecProviders(block: SimpleCodecRegistry.() -> Unit) {
        SimpleCodecRegistry.build(block).formats.values.forEach { registerSimpleProvider(it) }
    }

    private val currentSimpleCodecs = mutableMapOf<KClass<*>, SimpleCodecRegistry.SimpleCodec<*>>()

    /**
     * Registers [formatId] and [formatVersion] for historical reads using the SimpleCodec already
     * registered for [type]. The caller guarantees identical wire formats. The alias selects no
     * write layout and can be combined with [ClassLayoutBuilder.readAlias] after a class rename.
     */
    fun simpleCodecFormatAlias(type: KClass<*>, formatId: String, formatVersion: UInt = 1u) {
        val current = requireNotNull(currentSimpleCodecs[type]) { "No current SimpleCodec registered for ${type.java.name}" }
        val format = PayloadEncoding.Codec(formatId, formatVersion)
        val encoding = (current.encoding as? PayloadEncoding.DescribedCodec)?.copy(format = format) ?: format
        registerSimpleProvider(current.copy(encoding = encoding))
    }

    /** Registers a wire-compatible historical format for the current SimpleCodec of [T]. */
    inline fun <reified T : Any> simpleCodecFormatAlias(formatId: String, formatVersion: UInt = 1u) =
        simpleCodecFormatAlias(T::class, formatId, formatVersion)

    private val scalarReaders = mutableMapOf<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>()

    private fun <T : Any> registerSimpleProvider(codec: SimpleCodecRegistry.SimpleCodec<T>) {
        val format = requireNotNull(codec.encoding.scalarFormat)
        codecProvider(format.providerKey, codec.type) { SimpleCodecAdapterFactory(codec) }
        // Schema inspection represents a class literal by its name without loading that class.
        scalarReaders[format] = if (codec.type == KClass::class) { _ -> getString() } else { _ -> codec.get(this) }
    }

    /**
     * Registers the scalar formats in [block] and stores instances of their classes as separately
     * referenced records.
     */
    fun simpleReferenceClasses(block: SimpleCodecRegistry.() -> Unit) {
        registerSimpleCodecs(block, TypeKind.ReferenceType)
    }

    private fun registerSimpleCodecs(block: SimpleCodecRegistry.() -> Unit, kind: TypeKind) {
        val registry = SimpleCodecRegistry.build(block)
        registry.formats.values.forEach { registerSimpleProvider(it) }
        registry.codecs.values.forEach { registerSimpleCodec(it, kind) }
    }

    private fun <T : Any> registerSimpleCodec(codec: SimpleCodecRegistry.SimpleCodec<T>, kind: TypeKind) {
        currentSimpleCodecs[codec.type] = codec
        classLayoutBuilder(codec.type, null)
            .kind(kind)
            .setCodecFactory(SimpleCodecAdapterFactory(codec))
    }

    /**
     * Configures the layout of [kClass] with its existing or inferred storage kind and optional history ID
     * [fixedId].
     */
    fun <T : Any> type(kClass: KClass<T>, fixedId: UUID? = null, block: ClassLayoutBuilder<T>.() -> Unit): ClassLayoutBuilder<T> =
        classLayoutBuilder(kClass, fixedId).apply(block)

    /** Configures the layout of [T] with its existing or inferred storage kind. */
    inline fun <reified T : Any> type(fixedId: UUID? = null, noinline block: ClassLayoutBuilder<T>.() -> Unit): ClassLayoutBuilder<T> =
        type(T::class, fixedId, block)

    /** Applies [block] to each class using its existing or inferred storage kind. */
    fun types(vararg kClasses: KClass<*>, block: ClassLayoutBuilder<*>.() -> Unit) {
        kClasses.forEach { kClass -> type(kClass, null, block) }
    }

    /** Resolves the configured model and its discoverable dependencies into a runtime registry. */
    fun build(): ClassRegistry = build(discoverWriteClasses = true)

    internal fun build(discoverWriteClasses: Boolean): ClassRegistry {
        classes.values.forEach { it.registerRawProvider() }
        val bindings = mutableMapOf<VersionId, Lazy<ClassLayout<*>>>()
        val bindingClasses = mutableMapOf<VersionId, KClass<*>>()
        fun bind(builder: ClassLayoutBuilder<*>, version: StoredClassLayout) {
            val previous = bindingClasses.put(version.id, builder.kClass)
            require(previous == null) {
                "Layout ${version.id} claimed by ${previous?.java?.name} and ${builder.kClass.java.name}"
            }
            bindings[version.id] = lazy { builder.bindStored(version) }
        }
        fun revisions(name: String, range: UIntRange?): List<StoredClassLayout> {
            val chain = generateSequence(heads[name]) { it.previousVersion }.toList().asReversed()
            return if (range == null) chain else chain.filterIndexed { ordinal, _ -> ordinal.toUInt() in range }
        }
        for (builder in classes.values.toList()) {
            for ((name, range) in builder.readAliases) {
                revisions(name, range).forEach { bind(builder, it) }
            }
            val name = builder.historicClassName ?: continue
            val range = builder.historicVersions
            val matches = revisions(name, range)
            require(range != null || matches.size <= 1) {
                "Multiple stored layouts for $name. Specify a revision range for ${builder.kClass.java.name}"
            }
            require(matches.isNotEmpty()) { "No stored layout matches $name for ${builder.kClass.java.name}" }
            matches.forEach { bind(builder, it) }
        }
        val unavailable = unavailableImplicitLayouts()
        classes.keys.removeAll { it.java.name in unavailable }
        if (discoverWriteClasses) registerAvailableClasses(bindings.keys, unavailable)
        while (true) {
            val built = mutableMapOf<ClassLayoutBuilder<*>, ClassLayout<*>>()
            fun buildLayout(builder: ClassLayoutBuilder<*>): ClassLayout<*> = built.getOrPut(builder) {
                builder.buildWriteLayout { parentId ->
                    val parent = classes.values.first { it.id == parentId }
                    (buildLayout(parent).updatedVersion ?: requireNotNull(parent.storedVersion)).layout
                }.also { layout ->
                    if (layout.modality == ClassModality.Sealed) {
                        layout.kClass.directSealedSubtypes().filter { it.java.name !in unavailable }.forEach { classLayoutBuilder(it) }
                    }
                }
            }
            var processed = 0
            while (processed < classes.size) {
                // Building properties may discover more current classes.
                val batch = classes.values.drop(processed)
                processed += batch.size
                batch.filter { it.historicClassName == null }.forEach(::buildLayout)
            }
            // A changed ID can also change the stored shape of any layout that refers to it.
            // Each restored layout can advance only once, so cyclic references still converge.
            val layouts = built.values
            var changed = false
            for (layout in layouts) {
                if (classes.getValue(layout.kClass).advanceVersion(layout)) changed = true
            }
            if (!changed) {
                val wireIds = history?.let { assignWireLayouts(layouts.mapNotNull { it.updatedVersion }, it) }.orEmpty()
                val resolved = layouts.map { layout ->
                    val revision = layout.updatedVersion
                    val wireId = wireIds[layout.id]
                    if (revision == null || wireId == null || wireId == revision.id) layout
                    else layout.copyWith(revision = revision.copy(wireLayoutId = wireId))
                }
                return ClassRegistry(resolved, history, bindings, bindingClasses, scalarReaders.toMap(), indexProviders.toMap(), ::resolveTransientDefault, ::bindStoredLayout)
            }
        }
    }

    private fun bindStoredLayout(version: StoredClassLayout, names: Map<UUID, String>): ClassLayout<*> {
        val name = version.layout.className
        val type = requireNotNull(availableClass(name)) { "No JVM binding for $name at layout ${version.id}" }
        return ClassLayoutBuilder.fromStored(this, type, version).bindStored(version, names)
    }

    // A missing provider anywhere in a stored graph must not make an unrelated read fail at boot.
    private fun unavailableImplicitLayouts(): Set<String> {
        val explicit = (explicitModel ?: classes.keys).mapTo(mutableSetOf()) { it.java.name }
        val unavailable = mutableSetOf<String>()
        val schema = history ?: return emptySet()
        fun unavailableTarget(target: TypeRefTarget): Boolean = when (target) {
            is TypeRefTarget.Layout -> schema.layout(target.id)?.layout?.className in unavailable
            is TypeRefTarget.History -> schema.history(target.objectId).lastOrNull()?.layout?.className in unavailable
            else -> false
        }
        fun requiresUnavailableType(ref: StoredTypeRef): Boolean =
            unavailableTarget(ref.target) || ref.arguments.any(::requiresUnavailableType)
        fun requiresUnavailableBound(bound: TypeBound): Boolean =
            unavailableTarget(bound.target) || bound.arguments.any(::requiresUnavailableBound)
        do {
            val size = unavailable.size
            for ((name, head) in heads) {
                if (name in explicit || name in unavailable) continue
                val layout = head.layout
                val missing = layout.codecProvider?.let { it !in codecProviders } == true ||
                    layout.builderProvider?.let { it !in builderProviders } == true ||
                    layout.identityProvider?.let { it !in identityProviders } == true ||
                    layout.propertyLayouts.any { field -> field.defaultSupplierId?.let { it !in transientDefaults } == true }
                val format = layout.payloadEncoding.scalarFormat
                val encodingMissing = (format != null && (layout.rawCodecOverride || layout.codecProvider == null) &&
                    format.providerKey !in codecProviders) || layout.payloadEncoding.contentRoot?.slots()?.any(::requiresUnavailableType) == true
                val missingBound = layout.typeParameters.any { it.upperBounds.any(::requiresUnavailableBound) }
                if (missing || encodingMissing || missingBound || layout.supertypes.any(::requiresUnavailableBound) || layout.propertyLayouts.any { requiresUnavailableType(it.type) || requiresUnavailableBound(it.declaredType) }) {
                    unavailable.add(name)
                }
            }
        } while (size != unavailable.size)
        return unavailable
    }

    private fun registerAvailableClasses(boundIds: Set<VersionId>, unavailable: Set<String>) {
        for ((name, head) in heads) {
            if (name in unavailable) continue
            if (generateSequence(head) { it.previousVersion }.any { it.id !in boundIds }) {
                availableClass(name)?.let { classLayoutBuilder(it) }
            }
        }
    }

    private fun availableClass(name: String): KClass<*>? = classes.keys.firstOrNull { it.java.name == name } ?: try {
        Class.forName(name, false, javaClass.classLoader).kotlin
    } catch (_: ClassNotFoundException) {
        null
    } catch (_: NoClassDefFoundError) {
        null
    }
}
