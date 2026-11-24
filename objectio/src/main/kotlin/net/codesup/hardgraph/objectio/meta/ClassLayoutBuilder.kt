package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.codecs.*
import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties

typealias Encoder<T> = DataSink.(CodecContext, T) -> Unit
typealias Decoder<T> = DataSource.(CodecContext, UUID) -> T

class ClassLayoutBuilder<T : Any> internal constructor(
    val registryBuilder: ClassRegistryBuilder,
    initialId: UUID,
    val kClass: KClass<T>,
    val storedVersion: ClassLayoutVersion? = null,
) {


    internal companion object {
        fun <T : Any> fromStored(
            registryBuilder: ClassRegistryBuilder,
            kClass: KClass<T>,
            classLayoutVersion: ClassLayoutVersion
        ) =
            ClassLayoutBuilder(
                registryBuilder,
                classLayoutVersion.id,
                kClass,
                classLayoutVersion
            )
    }

    private var codecFactory: CodecFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    private val builtInSequence = kClass == Map::class || kClass == HashMap::class ||
            kClass == LinkedHashMap::class || kClass.java == ArrayList::class.java ||
            (kClass.java.isArray && !kClass.java.componentType.isPrimitive)
    internal var typeKind: TypeKind =
        if (kClass.isValue || builtInSequence) TypeKind.ValueType else TypeKind.ReferenceType
    private var customEncoder: Encoder<T>? = null
    private var customDecoder: Decoder<T>? = null
    internal var isSequence: Boolean = builtInSequence || kClass.isSubclassOf(Iterable::class)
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
            PropertyLayoutBuilder(registryBuilder, property).apply {
                storedProperties[property.name]?.let { stored ->
                    typeKind = stored.type.kind
                    elementTypeKind = stored.elementType?.kind
                    mapKeyTypeKind = stored.mapKeyType?.kind
                }
            }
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
        val builderFactory = objectBuilderFactory ?: if (builtInSequence) {
            InlineSequenceObjectBuilderStrategy.factory(kClass)
        } else {
            registryBuilder.objectBuilderStrategy.factory(kClass)
        }
        val reflectMembers = !isSequence && codecFactory !is SimpleCodecAdapterFactory<*>
        val selectedNames = if (reflectMembers) {
            builderFactory.resolveProperties().map { it.name }
        } else {
            emptySet()
        }

        val propertyLayouts = if (selectedNames.isEmpty()) emptyList() else properties
            .filterKeys { it.name in selectedNames }.values.map { it.build() }

        val codecFactory = OverrideCodecFactory(
            (codecFactory ?: registryBuilder.codecStrategy.factory(kClass)),
            customEncoder,
            customDecoder
        )

        val newStoredVersion = StoredClassLayout(
            kClass.java.name,
            propertyLayouts.map {
                it.toStoreVersion()
            }
        ).takeIf {
            storedVersion?.layout != it
        }?.let {
            ClassLayoutVersion(id, it, storedVersion)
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
            newStoredVersion
        )
    }
}

