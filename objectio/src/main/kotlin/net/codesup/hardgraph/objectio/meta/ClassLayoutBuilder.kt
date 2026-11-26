/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.meta.persistent.providerKey
import net.codesup.hardgraph.objectio.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.objectio.meta.persistent.isContainer
import net.codesup.hardgraph.objectio.meta.persistent.requiresProvider
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.codecs.*
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.impl.fixedMapArgumentTypes
import net.codesup.hardgraph.objectio.codecs.impl.fixedSequenceElementClasses
import net.codesup.hardgraph.objectio.codecs.impl.standardMapFactories
import net.codesup.hardgraph.objectio.codecs.impl.standardSequenceFactories
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.full.createType
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.declaredMemberProperties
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

    /** Use this JVM class to read the selected stored layouts. Omit the range for a single-layout history. */
    fun historicName(name: String, versions: UIntRange? = null) {
        require(name.isNotBlank() && versions?.isEmpty() != true)
        require(historicClassName == null) { "A historic name is already registered for ${kClass.java.name}" }
        historicClassName = name
        historicVersions = versions
    }

    private var codecId: ProviderId? = null
    private var builderId: ProviderId? = null
    private var identityId: ProviderId? = null

    fun codecProvider(id: ProviderId) {
        codecFactory = null
        codecId = id
    }
    fun builderProvider(id: ProviderId) {
        objectBuilderFactory = null
        builderId = id
    }
    fun identityProvider(id: ProviderId) {
        identityManager = null
        identityId = id
    }

    private var codecFactory: CodecFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    private val builtInSequence = kClass == Map::class || kClass == HashMap::class ||
            kClass == LinkedHashMap::class || kClass.java == ArrayList::class.java ||
            (kClass.java.isArray && !kClass.java.componentType.isPrimitive)
    internal var typeKind: TypeKind =
        storedVersion?.layout?.kind ?: if (kClass.isValue || kClass.java.isEnum || builtInSequence) TypeKind.ValueType else TypeKind.ReferenceType
    private var customEncoder: Encoder<T>? = null
    private var customDecoder: Decoder<T>? = null
    internal var isSequence: Boolean =
        storedVersion?.layout?.payloadEncoding?.isContainer ?:
            (builtInSequence || kClass in standardMapFactories || (!kClass.java.isEnum && kClass.isSubclassOf(Iterable::class)))
        private set
    private var fixedId: UUID? = null
    var id: VersionId = initialId
        private set

    internal fun useFixedId(fixedId: UUID) {
        require(this.fixedId == null || this.fixedId == fixedId) { "Conflicting fixed IDs for ${kClass.qualifiedName}" }
        this.fixedId = fixedId
        require(storedVersion == null || storedVersion.id.objectId == fixedId) {
            "Fixed ID for ${kClass.qualifiedName} differs from its stored history"
        }
        if (storedVersion == null) id = VersionId(fixedId)
    }

    internal fun advanceVersion(layout: ClassLayout<*>): Boolean {
        if (storedVersion == null || id != storedVersion.id || layout.updatedVersion == null) {
            return false
        }
        id = layout.updatedVersion.id
        return true
    }
    internal var identityManager: IdentityManager<T>? = null

    private val properties: Map<KProperty1<T, *>, PropertyLayoutBuilder<T, out Any>> by lazy {
        val storedProperties = storedVersion?.layout?.propertyLayouts.orEmpty().associateBy { it.name }
        kClass.declaredMemberProperties.associateWith { property ->
            PropertyLayoutBuilder(registryBuilder, kClass, property, storedProperties[property.name]?.type)
        }
    }

    fun setCodecFactory(factory: CodecFactory<T>): ClassLayoutBuilder<T> {
        codecId = factory.providerId
        codecId?.let { registryBuilder.codecProvider(it, kClass) { factory } }
        this.codecFactory = factory
        return this
    }

    fun setObjectBuilderFactory(factory: ObjectBuilderFactory<T>): ClassLayoutBuilder<T> {
        builderId = factory.providerId
        builderId?.let { registryBuilder.builderProvider(it, kClass) { factory } }
        this.objectBuilderFactory = factory
        return this
    }

    fun kind(typeKind: TypeKind): ClassLayoutBuilder<T> {
        require(typeKind != TypeKind.SoftReferenceType) { "Configure soft references on a property" }
        this.typeKind = typeKind
        return this
    }

    fun <V : Any> property(
        property: KProperty1<T, V?>,
        block: PropertyLayoutBuilder<T, out V>.() -> Unit
    ): PropertyLayoutBuilder<T, out V> {
        val declared = requireNotNull(properties[property]) {
            "Configure inherited property ${property.name} on its declaring class"
        }
        return (declared as PropertyLayoutBuilder<T, out V>).apply(block)
    }

    fun sequence(s: Boolean): ClassLayoutBuilder<T> {
        this.isSequence = s
        return this
    }

    private var customFormat: PayloadEncoding.Codec? = null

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

    fun encoder(block: Encoder<T>) {
        customEncoder = block
    }

    fun decoder(block: Decoder<T>) {
        customDecoder = block
    }

    fun identityManager(identityManager: IdentityManager<T>): ClassLayoutBuilder<T> {
        identityId = identityManager.providerId
        identityId?.let { registryBuilder.identityProvider(it, kClass) { identityManager } }
        this.identityManager = identityManager
        return this
    }

    private fun builderFactory(sequence: Boolean): ObjectBuilderFactory<T> =
        objectBuilderFactory ?: if (sequence &&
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
        val wire = stored.payloadEncoding as? PayloadEncoding.Codec
            ?: return selected ?: codecFactory ?: registryBuilder.codecStrategy.factory(kClass)
        if (selected != null && !stored.rawCodecOverride) return selected
        val wireFactory = codec(wire.providerKey, layout)
        require(!stored.rawCodecOverride || selected == null || wireFactory is OverrideCodecFactory) {
            "Register raw codec provider ${wire.providerKey} to compose with ${stored.codecProvider} for layout $layout"
        }
        return if (wireFactory is OverrideCodecFactory) {
            wireFactory.withDelegate(selected ?: codecFactory ?: registryBuilder.codecStrategy.factory(kClass), isSequence)
        } else wireFactory
    }

    /** Apply the stored selection over bootstrap defaults, before application overrides are configured. */
    internal fun restoreProviderSelections() {
        val stored = storedVersion?.layout ?: return
        if (stored.codecProvider != null || stored.rawCodecOverride || stored.payloadEncoding is PayloadEncoding.Codec) {
            codecFactory = null
        }
        if (stored.builderProvider != null) objectBuilderFactory = null
        if (stored.identityProvider != null) identityManager = null
    }

    internal fun bindStored(historical: StoredClassLayout): ClassLayout<T> {
        val stored = historical.layout
        val selectedCodecFactory = storedCodec(stored, historical.id)
        val builderFactory = stored.builderProvider?.let { builder(it, historical.id) } ?: builderFactory(stored.payloadEncoding.isContainer)
        val manager = stored.identityProvider?.let { identity(it, historical.id) } ?: identityManager ?: registryBuilder.identityManagerFactory.identityManager()
        val configuredCodec = OverrideCodecFactory(selectedCodecFactory, null, null, null, isSequence)
        val layout = ClassLayout(
            historical.id, kClass, historical.layout.kind, historical.layout.payloadEncoding, historical.layout.inlineTypeTag, emptyList(),
            configuredCodec, builderFactory, manager, null, classKind = stored.classKind, modality = stored.modality,
        ).historicalLayout(historical)
        if (!kClass.isAbstract && !kClass.java.isInterface && builderFactory is ValueConstructorObjectBuilderFactory && selectedCodecFactory is DefaultClassValueCodecFactory && customDecoder == null) {
            val fields = layout.propertyLayouts.map { it.prop.name } + stored.inheritedPropertyNames
            builderFactory.validateConstructorFields(historical.id, fields)
        }
        return layout
    }

    internal fun buildWriteLayout(): ClassLayout<T> {
        val stored = storedVersion?.layout
        val selectedCodecId = codecId ?: stored?.codecProvider?.takeIf { codecFactory == null && customFormat == null }
        val selectedBuilderId = builderId ?: stored?.builderProvider?.takeIf { objectBuilderFactory == null }
        val selectedIdentityId = identityId ?: stored?.identityProvider?.takeIf { identityManager == null }
        val selectedCodecFactory = codecFactory ?: when {
            codecId != null -> codec(requireNotNull(codecId), id)
            stored != null && stored.requiresProvider && customFormat == null -> storedCodec(stored, id)
            else -> registryBuilder.codecStrategy.factory(kClass)
        }
        val builderFactory = selectedBuilderId?.let { builder(it, id) } ?: builderFactory(isSequence)
        val manager = selectedIdentityId?.let { identity(it, id) } ?: identityManager ?: registryBuilder.identityManagerFactory.identityManager()
        val configuredCodec = OverrideCodecFactory(selectedCodecFactory, customEncoder, customDecoder, customFormat, isSequence)
        val encoding = configuredCodec.payloadEncoding(kClass, isSequence)
        val classKind = kClass.declarationKind()
        val modality = kClass.declarationModality()
        val tag = if (kClass.isFinal || kClass.java.isEnum) InlineTypeTag.None else InlineTypeTag.RuntimeLayoutVersionId
        val reflectMembers = !isSequence && selectedCodecFactory !is SimpleCodecAdapterFactory<*>
        val selectedNames = if (reflectMembers) {
            buildSet {
                builderFactory.resolveProperties().mapTo(this) { it.name }
                if (builderFactory is ValueConstructorObjectBuilderFactory && (kClass.isAbstract || kClass.java.isInterface)) {
                    kClass.declaredMemberProperties.filter { it.isAbstract }.mapTo(this) { it.name }
                }
            }
        } else {
            emptySet()
        }

        val supertypes = kClass.supertypes.map { registryBuilder.declarationType(kClass, it) }
        val parameters = registryBuilder.declaredParameters(kClass)
        val propertyLayouts = if (selectedNames.isEmpty()) emptyList() else properties
            .filterKeys { it.name in selectedNames }.values.map { it.build() }

        val newStoredVersion = StoredClassLayoutStructure(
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
            (selectedNames - propertyLayouts.map { it.prop.name }.toSet()).sorted(),
            classKind, modality,
        ).takeIf {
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
            if (isSequence) fixedCollectionArgumentTypes(kClass).map { registryBuilder.concreteTypeRef(it) } else emptyList(),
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

