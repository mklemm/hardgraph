package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.codecs.*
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
import kotlin.reflect.full.memberProperties
import kotlin.reflect.jvm.jvmErasure

typealias Encoder<T> = DataSink.(CodecContext, T) -> Unit
typealias Decoder<T> = DataSource.(CodecContext, UUID) -> T

class ClassLayoutBuilder<T : Any> internal constructor(
    val registryBuilder: ClassRegistryBuilder,
    initialId: UUID,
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

    private var codecFactory: CodecFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    private val builtInSequence = kClass == Map::class || kClass == HashMap::class ||
            kClass == LinkedHashMap::class || kClass.java == ArrayList::class.java ||
            (kClass.java.isArray && !kClass.java.componentType.isPrimitive)
    internal var typeKind: TypeKind =
        if (kClass.isValue || kClass.java.isEnum || builtInSequence) TypeKind.ValueType else TypeKind.ReferenceType
    private var customEncoder: Encoder<T>? = null
    private var customDecoder: Decoder<T>? = null
    internal var isSequence: Boolean =
        builtInSequence || kClass in standardMapFactories || (!kClass.java.isEnum && kClass.isSubclassOf(Iterable::class))
        private set
    private var fixedId: UUID? = null
    var id: UUID = initialId
        private set

    internal fun useFixedId(fixedId: UUID) {
        require(this.fixedId == null || this.fixedId == fixedId) { "Conflicting fixed IDs for ${kClass.qualifiedName}" }
        this.fixedId = fixedId
        id = fixedId
    }

    internal fun advanceVersion(layout: ClassLayout<*>): Boolean {
        if (fixedId != null || storedVersion == null || id != storedVersion.id || layout.updatedVersion == null) {
            return false
        }
        id = UUID.randomUUID()
        return true
    }
    internal var identityManager: IdentityManager<T>? = null

    private val properties: Map<KProperty1<T, *>, PropertyLayoutBuilder<T, out Any>> by lazy {
        val storedProperties = storedVersion?.layout?.propertyLayouts.orEmpty().associateBy { it.name }
        kClass.memberProperties.associateWith { property ->
            PropertyLayoutBuilder(registryBuilder, kClass, property, storedProperties[property.name]?.type)
        }
    }

    fun setCodecFactory(factory: CodecFactory<T>): ClassLayoutBuilder<T> {
        this.codecFactory = factory
        return this
    }

    fun setObjectBuilderFactory(factory: ObjectBuilderFactory<T>): ClassLayoutBuilder<T> {
        this.objectBuilderFactory = factory
        return this
    }

    fun kind(typeKind: TypeKind): ClassLayoutBuilder<T> {
        this.typeKind = typeKind
        return this
    }

    fun <V : Any> property(
        property: KProperty1<T, V?>,
        block: PropertyLayoutBuilder<T, out V>.() -> Unit
    ): PropertyLayoutBuilder<T, out V> {
        return (this.properties[property] as PropertyLayoutBuilder<T, out V>).apply(block)
    }

    fun sequence(s: Boolean): ClassLayoutBuilder<T> {
        this.isSequence = s
        return this
    }

    fun encoder(block: Encoder<T>) {
        customEncoder = block
    }

    fun decoder(block: Decoder<T>) {
        customDecoder = block
    }

    fun identityManager(identityManager: IdentityManager<T>): ClassLayoutBuilder<T> {
        this.identityManager = identityManager
        return this
    }

    internal fun build(): ClassLayout<T> {
        val selectedCodecFactory = codecFactory ?: registryBuilder.codecStrategy.factory(kClass)
        val builderFactory = objectBuilderFactory ?: if (isSequence &&
            (builtInSequence || kClass in standardSequenceFactories || kClass in standardMapFactories)
        ) {
            InlineSequenceObjectBuilderStrategy.factory(kClass)
        } else {
            registryBuilder.objectBuilderStrategy.factory(kClass)
        }
        val reflectMembers = !isSequence && selectedCodecFactory !is SimpleCodecAdapterFactory<*>
        val selectedNames = if (reflectMembers) {
            builderFactory.resolveProperties().map { it.name }
        } else {
            emptySet()
        }

        val propertyLayouts = if (selectedNames.isEmpty()) emptyList() else properties
            .filterKeys { it.name in selectedNames }.values.map { it.build() }

        val codecFactory = OverrideCodecFactory(
            selectedCodecFactory,
            customEncoder,
            customDecoder
        )

        val newStoredVersion = StoredClassLayoutStructure(
            kClass.java.name,
            propertyLayouts.map {
                it.toStoreVersion()
            }
        ).takeIf {
            storedVersion?.layout != it
        }?.let {
            StoredClassLayout(id, it, storedVersion)
        }

        return ClassLayout(
            id,
            kClass,
            typeKind,
            isSequence,
            propertyLayouts,
            codecFactory,
            builderFactory,
            identityManager ?: registryBuilder.identityManagerFactory.identityManager(),
            newStoredVersion,
            if (isSequence) fixedCollectionArgumentTypes(kClass).map { registryBuilder.concreteTypeRef(it) } else emptyList(),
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

