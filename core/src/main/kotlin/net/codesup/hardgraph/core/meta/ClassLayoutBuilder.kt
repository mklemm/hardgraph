/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.meta.persistent.scalarFormat
import net.codesup.hardgraph.core.meta.persistent.orderProperties
import net.codesup.hardgraph.core.meta.persistent.mapSlots
import net.codesup.hardgraph.core.meta.persistent.providerKey
import net.codesup.hardgraph.core.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.core.meta.persistent.requiresProvider
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.IdentityManager
import net.codesup.hardgraph.core.codecs.*
import net.codesup.hardgraph.core.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.core.codecs.impl.fixedMapArgumentTypes
import net.codesup.hardgraph.core.codecs.impl.fixedSequenceElementClasses
import net.codesup.hardgraph.core.codecs.impl.standardMapFactories
import net.codesup.hardgraph.core.codecs.impl.standardSequenceFactories
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.full.createType
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.jvm.javaGetter
import kotlin.reflect.jvm.javaField
import kotlin.reflect.jvm.jvmErasure

/** Writes a class payload to the receiving data sink with access to the current codec context. */
typealias Encoder<T> = DataSink.(CodecContext, T) -> Unit
/**
 * Restores a value from the receiving data source using the codec context and the ID supplied
 * for that decode.
 */
typealias Decoder<T> = DataSource.(CodecContext, VersionId) -> T

/**
 * Configures one class’s persistence rules, including its storage kind, property overrides, and
 * bindings for historical revisions.
 *
 * @property registryBuilder Registry builder that resolves type dependencies and provider registrations for this class.
 * @property kClass Runtime class for which this binding is being configured.
 * @property storedVersion Persisted layout used as the starting point for this binding, or null for a new registration.
 */
class ClassLayoutBuilder<T : Any> internal constructor(
    val registryBuilder: ClassRegistryBuilder,
    initialId: VersionId,
    val kClass: KClass<T>,
    val storedVersion: StoredClassLayout? = null,
) {


    internal companion object {
        fun <T : Any> fromStored(
            registryBuilder: ClassRegistryBuilder,
            kClass: KClass<T>,
            storedClassLayout: StoredClassLayout
        ) =
            ClassLayoutBuilder(
                registryBuilder,
                storedClassLayout.id,
                kClass,
                storedClassLayout
            )
    }

    internal var historicClassName: String? = null
        private set
    internal var historicVersions: UIntRange? = null
        private set

    internal val readAliases = mutableSetOf<Pair<String, UIntRange?>>()

    /**
     * Binds every stored revision named [name] to this runtime type for reads. An absent name
     * is ignored on fresh stores. New writes use the current class layout. Register any older
     * codec formats required by those revisions separately. Use [historicName] when a dedicated
     * migration class should read only selected layout revisions.
     */
    fun readAlias(name: String) = readAlias(name, simpleCodecFormatVersion = null)

    /**
     * Use after a rename when this writable class can read every layout revision under [name].
     * For revision-specific, read-only migration classes, see [historicName]. Supplying [simpleCodecFormatVersion] also
     * registers [name] as a historical format ID at that version for the already registered
     * SimpleCodec. Use this option when the historical bytes match the current codec.
     */
    fun readAlias(name: String, simpleCodecFormatVersion: UInt?) =
        registerReadAlias(name, null, simpleCodecFormatVersion)

    /**
     * Binds only the inclusive [versions] of the former JVM binary [name] to this writable type.
     * Positions count schema revisions from zero, oldest first. Unmatched revisions remain available
     * for other bindings, including [historicName]. With no matching revisions this alias has no effect
     * on class binding. Supply [simpleCodecFormatVersion] to also register a compatible scalar format.
     */
    fun readAlias(name: String, versions: UIntRange, simpleCodecFormatVersion: UInt? = null) =
        registerReadAlias(name, versions, simpleCodecFormatVersion)

    private fun registerReadAlias(name: String, versions: UIntRange?, simpleCodecFormatVersion: UInt?) {
        require(name.isNotBlank() && name != kClass.java.name) { "Expected a former class name for ${kClass.java.name}" }
        require(historicClassName == null) { "A read alias requires a current write registration" }
        require(versions?.isEmpty() != true) { "Empty schema revision range for $name" }
        if (simpleCodecFormatVersion != null) registryBuilder.simpleCodecFormatAlias(kClass, name, simpleCodecFormatVersion)
        readAliases.add(name to versions)
    }

    /**
     * Makes this type a read-only migration class for layouts stored under the JVM binary [name].
     * Use [readAlias] when a single current, writable class can read all revisions under a former name.
     *
     * [versions] selects an inclusive range of schema revisions, numbered from zero in predecessor
     * order, oldest first. A matching stored revision is required. Omit the range for a single-layout
     * history. To read two shapes of the same stored class, register disjoint ranges in the model DSL:
     *
     * ```kotlin
     * referenceClass<LegacyReceiptV1> { historicName("example.Receipt", versions = 0u..0u) }
     * referenceClass<LegacyReceiptV2> { historicName("example.Receipt", versions = 1u..1u) }
     * ```
     */
    fun historicName(name: String, versions: UIntRange? = null) {
        require(name.isNotBlank() && versions?.isEmpty() != true)
        require(historicClassName == null) { "A historic name is already registered for ${kClass.java.name}" }
        require(readAliases.isEmpty()) { "A read alias requires a current write registration" }
        historicClassName = name
        historicVersions = versions
    }

    private var codecId: ProviderId? = null
    private var builderId: ProviderId? = null
    private var identityId: ProviderId? = null

    /** Selects the codec factory registered under [id] for this layout. */
    fun codecProvider(id: ProviderId) {
        useStoredContent = false
        codecFactory = null
        codecId = id
    }
    /** Selects the object builder factory registered under [id] for decoding this layout. */
    fun builderProvider(id: ProviderId) {
        objectBuilderFactory = null
        builderId = id
    }
    /** Selects the identity manager registered under [id] for instances of this layout. */
    fun identityProvider(id: ProviderId) {
        identityManager = null
        identityId = id
    }

    private var useStoredContent = storedVersion != null
    private var codecFactory: CodecFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    private val builtInSequence = kClass == Map::class || kClass == HashMap::class ||
            kClass == LinkedHashMap::class || kClass.java == ArrayList::class.java ||
            (kClass.java.isArray && !kClass.java.componentType.isPrimitive)
    internal var typeKind: TypeKind =
        storedVersion?.layout?.kind ?: if (kClass.isValue || kClass.java.isEnum || builtInSequence) TypeKind.ValueType else TypeKind.ReferenceType
    // An open declaration with an untagged inline encoding records the opt-in in the stored schema.
    private var forceFinalInline = storedVersion?.layout?.let {
        !kClass.java.isEnum && it.modality == ClassModality.Open && it.inlineTypeTag == InlineTypeTag.None
    } == true

    /** Writes inline values with the declared codec and requires an exact runtime class.
     * Pass false to resume the tag policy inferred from the JVM declaration.
     */
    fun finalInline(enabled: Boolean = true) {
        require(!enabled || kClass.isFinal || kClass.java.isEnum || kClass.declarationModality() == ClassModality.Open) {
            "Final inline values require a concrete class: ${kClass.java.name}"
        }
        forceFinalInline = enabled
    }

    private var customEncoder: Encoder<T>? = null
    private var customDecoder: Decoder<T>? = null
    private var fixedId: UUID? = null
    /** Candidate schema revision ID. Building the registry can advance it when the declaration changes. */
    var id: VersionId = initialId
        private set

    internal fun useFixedId(fixedId: UUID, bootstrap: Boolean) {
        require(this.fixedId == null || this.fixedId == fixedId) { "Conflicting fixed IDs for ${kClass.qualifiedName}" }
        this.fixedId = fixedId
        require(storedVersion == null || storedVersion.id.objectId == fixedId) {
            "Fixed ID for ${kClass.qualifiedName} differs from its stored history"
        }
        if (storedVersion == null) {
            if (bootstrap) id = VersionId.bootstrap(fixedId)
            else if (id.objectId != fixedId) id = VersionId(fixedId)
        }
    }

    internal fun advanceVersion(layout: ClassLayout<*>): Boolean {
        if (storedVersion == null || id != storedVersion.id || layout.updatedVersion == null) {
            return false
        }
        id = layout.updatedVersion.id
        return true
    }
    internal var identityManager: IdentityManager<T>? = null

    private val declaredPropertyBuilders = lazy {
        kClass.declaredMemberProperties.associateWith { property ->
            val localId = if (id == VersionId.bootstrap(id.objectId))
                UUID.nameUUIDFromBytes("${id.objectId}.${property.name}".encodeToByteArray()) else UUID.randomUUID()
            PropertyLayoutBuilder(registryBuilder, kClass, property, storedVersion, localId)
        }
    }

    private val properties: Map<KProperty1<T, *>, PropertyLayoutBuilder<T, out Any>> by declaredPropertyBuilders

    private val slotBuilders = mutableMapOf<Int, TypeRefLayoutBuilder>()

    /** Refines a leaf in the codec's content descriptor. Slots are numbered in depth-first wire order. */
    fun contentSlot(index: Int, configure: TypeRefLayoutBuilder.() -> Unit) {
        require(index >= 0) { "Negative content slot $index" }
        slotBuilders.getOrPut(index, ::TypeRefLayoutBuilder).configure()
    }

    private fun writeEncoding(factory: PayloadEncoding, stored: PayloadEncoding?): PayloadEncoding {
        if (factory is PayloadEncoding.DescribedCodec)
            return configureContent(factory.copy(root = factory.root.mapSlots(registryBuilder::refreshWireType)))
        if (useStoredContent && stored is PayloadEncoding.DescribedCodec && stored.format == factory)
            return configureContent(stored.copy(root = stored.root.mapSlots(registryBuilder::refreshWireType)))
        val base = if (useStoredContent && factory is PayloadEncoding.Content && stored is PayloadEncoding.Content)
            stored.copy(root = stored.root.mapSlots(registryBuilder::refreshWireType))
        else factory
        return configureContent(base)
    }

    private fun configureContent(encoding: PayloadEncoding): PayloadEncoding {
        if (slotBuilders.isEmpty()) return encoding
        require(encoding is PayloadEncoding.Content) { "No content slots on ${kClass.java.name}" }
        var index = 0
        val root = encoding.root.mapSlots { slot ->
            slotBuilders[index++]?.resolve(registryBuilder, kClass, slot) ?: slot
        }
        require(slotBuilders.keys.all { it < index }) { "Unknown content slot on ${kClass.java.name} ($index slots)" }
        return PayloadEncoding.Content(root)
    }

    /** Registers both factories and selects their respective provider IDs for this layout. */
    fun providers(codec: CodecFactory<T>, builder: ObjectBuilderFactory<T>) {
        val (codecId, builderId) = registryBuilder.providers(kClass, codec, builder)
        codecProvider(codecId)
        builderProvider(builderId)
    }

    /** Uses [factory] to describe and encode this layout and registers its provider ID when present. */
    fun setCodecFactory(factory: CodecFactory<T>): ClassLayoutBuilder<T> {
        useStoredContent = false
        codecId = factory.providerId
        codecId?.let { registryBuilder.codecProvider(it, kClass) { factory } }
        this.codecFactory = factory
        return this
    }

    /**
     * Uses [factory] to select persistent properties and construct decoded instances. Registers its
     * provider ID when present.
     */
    fun setObjectBuilderFactory(factory: ObjectBuilderFactory<T>): ClassLayoutBuilder<T> {
        builderId = factory.providerId
        builderId?.let { registryBuilder.registerBuilderFactory(it, kClass, factory) }
        this.objectBuilderFactory = factory
        return this
    }

    /** Sets the class's default storage kind. Configure soft references on individual properties or content slots. */
    fun kind(typeKind: TypeKind): ClassLayoutBuilder<T> {
        require(typeKind != TypeKind.SoftReferenceType) { "Configure soft references on a property" }
        this.typeKind = typeKind
        return this
    }

    /**
     * Configures the declared [property] and returns its builder. Configure inherited properties on their
     * declaring class.
     */
    fun <V : Any> property(
        property: KProperty1<T, V?>,
        block: PropertyLayoutBuilder<T, V>.() -> Unit
    ): PropertyLayoutBuilder<T, V> {
        val declared = requireNotNull(properties[property]) {
            "Configure inherited property ${property.name} on its declaring class"
        }
        return (declared as PropertyLayoutBuilder<T, V>).apply(block)
    }

    private var customFormat: PayloadEncoding.Codec? = null

    /** Identifies the wire format of the custom encoder or decoder by [id] and [version] for subsequent binding. */
    fun codecFormat(id: String, version: UInt = 1u) {
        customFormat = PayloadEncoding.Codec(id, version)
    }

    private val registeredRawFormats = mutableSetOf<ProviderId>()

    internal fun registerRawProvider() {
        val format = customFormat ?: return
        if ((customEncoder != null || customDecoder != null) && format.providerKey !in registeredRawFormats) {
            registryBuilder.rawCodecProvider(format.providerKey, kClass, customEncoder, customDecoder)
            registeredRawFormats.add(format.providerKey)
        }
    }

    /**
     * Overrides the function that writes this class's payload. Pair with [codecFormat] to identify the
     * custom format.
     */
    fun encoder(block: Encoder<T>) {
        customEncoder = block
    }

    /** Overrides the function that reads this class's payload. Pair with [codecFormat] to identify the custom format. */
    fun decoder(block: Decoder<T>) {
        customDecoder = block
    }

    /** Uses [identityManager] to obtain and assign revision IDs and registers its provider ID when present. */
    fun identityManager(identityManager: IdentityManager<T>): ClassLayoutBuilder<T> {
        identityId = identityManager.providerId
        identityId?.let { registryBuilder.identityProvider(it, kClass) { identityManager } }
        this.identityManager = identityManager
        return this
    }

    private fun builderFactory(encoding: PayloadEncoding): ObjectBuilderFactory<T> =
        objectBuilderFactory ?: if (encoding is PayloadEncoding.Content &&
            (builtInSequence || kClass in standardSequenceFactories || kClass in standardMapFactories)
        ) {
            InlineSequenceObjectBuilderStrategy.factory(kClass)
        } else {
            registryBuilder.objectBuilderStrategy.factory(kClass)
        }

    // Each table checks the target class at registration/lookup, or uses a polymorphic strategy.
    @Suppress("UNCHECKED_CAST")
    private fun codec(id: ProviderId, layout: VersionId) =
        registryBuilder.codecProviders.resolve(id, kClass, layout) as CodecFactory<T>

    @Suppress("UNCHECKED_CAST")
    private fun builder(id: ProviderId, layout: VersionId) =
        registryBuilder.builderProviders.resolve(id, kClass, layout) as ObjectBuilderFactory<T>

    @Suppress("UNCHECKED_CAST")
    private fun identity(id: ProviderId, layout: VersionId) =
        registryBuilder.identityProviders.resolve(id, kClass, layout) as IdentityManager<T>

    private fun storedCodec(stored: StoredClassLayoutStructure, layout: VersionId): CodecFactory<T> {
        val selected = stored.codecProvider?.let { codec(it, layout) }
        val wire = stored.payloadEncoding.scalarFormat
            ?: return selected ?: codecFactory ?: registryBuilder.codecStrategy.factory(kClass)
        if (selected != null && !stored.rawCodecOverride) return selected
        val wireFactory = codec(wire.providerKey, layout)
        require(!stored.rawCodecOverride || selected == null || wireFactory is OverrideCodecFactory) {
            "Register raw codec provider ${wire.providerKey} to compose with ${stored.codecProvider} for layout $layout"
        }
        return if (wireFactory is OverrideCodecFactory) {
            wireFactory.withDelegate(selected ?: codecFactory ?: registryBuilder.codecStrategy.factory(kClass))
        } else wireFactory
    }

    /** Apply the stored selection over bootstrap defaults, before application overrides are configured. */
    internal fun restoreProviderSelections() {
        val stored = storedVersion?.layout ?: return
        useStoredContent = true
        if (stored.codecProvider != null || stored.rawCodecOverride || stored.payloadEncoding.scalarFormat != null) {
            codecFactory = null
        }
        if (stored.builderProvider != null) objectBuilderFactory = null
        if (stored.identityProvider != null) identityManager = null
    }

    internal fun bindStored(
        historical: StoredClassLayout, bindingNames: Map<UUID, String> = emptyMap(),
    ): ClassLayout<T> {
        val stored = historical.layout
        val selectedCodecFactory = storedCodec(stored, historical.id)
        val builderFactory = stored.builderProvider?.let { builder(it, historical.id) } ?: builderFactory(stored.payloadEncoding)
        val manager = stored.identityProvider?.let { identity(it, historical.id) } ?: identityManager ?: registryBuilder.identityManagerFactory.identityManager()
        val configuredCodec = OverrideCodecFactory(selectedCodecFactory, null, null, null)
        return ClassLayout(
            historical.id, kClass, historical.layout.kind, historical.layout.payloadEncoding, historical.layout.inlineTypeTag, emptyList(),
            configuredCodec, builderFactory, manager, null, classKind = stored.classKind, modality = stored.modality,
        ).historicalLayout(historical, bindingNames, registryBuilder::resolveTransientDefault,
            properties.filterValues { it.lazyRead }.keys.mapTo(mutableSetOf()) { it.name })
    }

    private fun writeCodecFactory(): CodecFactory<T> {
        val stored = storedVersion?.layout
        return codecFactory ?: when {
            codecId != null -> codec(requireNotNull(codecId), id)
            stored != null && stored.requiresProvider && customFormat == null -> storedCodec(stored, id)
            else -> registryBuilder.codecStrategy.factory(kClass)
        }
    }

    private fun constructionEncoding(encoding: PayloadEncoding, codec: CodecFactory<T>): PayloadEncoding =
        if (customEncoder != null || customDecoder != null) codec.payloadEncoding(kClass) else encoding

    private fun selectedProperties(
        constructionEncoding: PayloadEncoding,
        codec: CodecFactory<T>,
        builder: ObjectBuilderFactory<T>,
    ): Set<KProperty1<T, *>> =
        if (constructionEncoding !is PayloadEncoding.Content && codec.includesBuilderProperties)
            builder.resolveProperties()
        else emptySet()

    private fun declaredPropertiesInWireOrder(
        selected: Set<KProperty1<T, *>>,
        stored: StoredClassLayoutStructure?,
    ): List<PropertyLayout<T, *>> {
        if (selected.isEmpty()) return emptyList()
        val selectedNames = selected.mapTo(mutableSetOf()) { it.name }
        val oldPositions = stored?.propertyLayouts.orEmpty().mapIndexed { index, field -> field.localId to index }.toMap()
        return properties.filterKeys { it.name in selectedNames }.values.map { it.build() }
            .sortedWith(compareBy({ oldPositions[it.localId] ?: Int.MAX_VALUE }, { it.prop.name }))
    }

    internal fun buildWriteLayout(descriptor: (VersionId) -> StoredClassLayoutStructure): ClassLayout<T> {
        val stored = storedVersion?.layout
        val selectedCodecId = codecId ?: stored?.codecProvider?.takeIf { codecFactory == null && customFormat == null }
        val selectedBuilderId = builderId ?: stored?.builderProvider?.takeIf { objectBuilderFactory == null }
        val selectedIdentityId = identityId ?: stored?.identityProvider?.takeIf { identityManager == null }
        val selectedCodecFactory = writeCodecFactory()
        val configuredCodec = OverrideCodecFactory(selectedCodecFactory, customEncoder, customDecoder, customFormat)
        val factoryEncoding = configuredCodec.payloadEncoding(kClass)
        val encoding = writeEncoding(factoryEncoding, stored?.payloadEncoding)
        val constructionEncoding = constructionEncoding(encoding, selectedCodecFactory)
        val builderFactory = selectedBuilderId?.let { builder(it, id) } ?: builderFactory(constructionEncoding)
        val manager = selectedIdentityId?.let { identity(it, id) } ?: identityManager ?: registryBuilder.identityManagerFactory.identityManager()
        val classKind = kClass.declarationKind()
        val modality = kClass.declarationModality()
        val tag = if (forceFinalInline || kClass.isFinal || kClass.java.isEnum) InlineTypeTag.None else InlineTypeTag.RuntimeLayoutVersionId
        val selected = selectedProperties(constructionEncoding, selectedCodecFactory, builderFactory)
        if (declaredPropertyBuilders.isInitialized()) {
            for ((property, config) in properties) if (config.transient == true) {
                require(encoding == PayloadEncoding.OrderedProperties && selected.any { it.name == property.name }) {
                    "Transient property $property requires a builder-selected ordered property"
                }
            }
        }
        val supertypes = kClass.supertypes.map { registryBuilder.declarationType(kClass, it) }
        val parameters = registryBuilder.declaredParameters(kClass)
        val propertyLayouts = declaredPropertiesInWireOrder(selected, stored)

        val structure = StoredClassLayoutStructure(
            kClass.java.name,
            propertyLayouts.map {
                it.toStoreVersion()
            },
            typeKind,
            encoding,
            tag,
            selectedCodecId ?: selectedCodecFactory.providerId,
            selectedBuilderId ?: builderFactory.providerId,
            selectedIdentityId ?: manager.providerId ?: registryBuilder.identityManagerFactory.providerId.takeIf { identityManager == null },
            customEncoder != null || customDecoder != null ||
                (codecFactory == null && codecId == null && stored?.rawCodecOverride == true),
            parameters,
            supertypes,
            classKind = classKind, modality = modality,
        )
        val declaredNames = propertyLayouts.mapTo(mutableSetOf()) { it.prop.name }
        val inherited = selected.filter { it.name !in declaredNames }.mapTo(linkedSetOf()) { prop ->
            val owner = requireNotNull(prop.javaGetter?.declaringClass ?: prop.javaField?.declaringClass) {
                "Cannot determine the declaring class of $prop"
            }
            registryBuilder.classLayoutBuilder(owner.kotlin).id.objectId to prop.name
        }
        val order = structure.orderProperties(id, inherited, stored, descriptor)
        val newStoredVersion = structure.copy(propertyOrder = order).takeIf {
            storedVersion?.layout != it
        }?.let {
            val versionId = if (id == storedVersion?.id) id.next() else id
            StoredClassLayout(versionId, it, storedVersion)
        }

        return ClassLayout(
            id,
            kClass,
            typeKind,
            encoding,
            tag,
            propertyLayouts,
            configuredCodec,
            builderFactory,
            manager,
            newStoredVersion,
            if (constructionEncoding is PayloadEncoding.Content) fixedCollectionArgumentTypes(kClass).map { registryBuilder.concreteTypeRef(it) } else emptyList(),
            parameters,
            supertypes,
            classKind, modality,
        )
    }
}

internal fun fixedCollectionArgumentTypes(kClass: KClass<*>): List<KType> {
    fixedMapArgumentTypes[kClass]?.let { return it }
    val component = kClass.java.componentType
    val element = if (component?.isPrimitive == true) component.kotlin else fixedSequenceElementClasses[kClass]
    return element?.let { listOf(it.createType()) }.orEmpty()
}

private fun ClassRegistryBuilder.concreteTypeRef(type: KType): TypeRef<*> =
    createTypeRef(type.jvmErasure, type.isMarkedNullable).copy(
        arguments = type.arguments.map { concreteTypeRef(requireNotNull(it.type)) },
    )

