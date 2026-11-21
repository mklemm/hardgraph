package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.*
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.declaredMemberProperties

typealias Encoder<T> = DataSink.(SerializerContext, T) -> Unit
typealias Decoder<T> = DataSource.(SerializerContext, UUID) -> T

class ClassLayoutBuilder<T : Any>(val registryBuilder: ClassRegistryBuilder, val id: UUID, val kClass: KClass<T>) {
    private val sequenceKind = SequenceKind.forClass(kClass)
    private val properties = (if (sequenceKind == null) kClass.declaredMemberProperties else emptyList()).map {
        PropertyLayoutBuilder(registryBuilder, it)
    }

    private var serializerFactory: SerializerFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    internal var isValueClass: Boolean? = null
    private var customEncoder: Encoder<T>? = null
    private var customDecoder: Decoder<T>? = null

    fun setSerializerFactory(factory: SerializerFactory<T>): ClassLayoutBuilder<T> {
        this.serializerFactory = factory
        return this
    }

    fun setObjectBuilderFactory(factory: ObjectBuilderFactory<T>): ClassLayoutBuilder<T> {
        this.objectBuilderFactory = factory
        return this
    }

    fun kind(typeKind: TypeKind): ClassLayoutBuilder<T> {
        this.isValueClass = typeKind == TypeKind.ValueType
        return this
    }

    fun encoder(block: Encoder<T>) {
        customEncoder = block
    }

    fun decoder(block: Decoder<T>) {
        customDecoder = block
    }

    fun build(): ClassLayout<T> {
        val supertypes = if (sequenceKind == null) {
            kClass.supertypes.map { registryBuilder.supertypeLayout(kClass, it) }
        } else {
            emptyList()
        }
        val codecFactory = OverrideCodecFactory<T>((serializerFactory ?: registryBuilder.serializerStrategy.factory(kClass)), customEncoder, customDecoder)
        return ClassLayout(
            id,
            kClass,
            kClass.isValue || isValueClass == true || (sequenceKind != null && isValueClass == null),
            supertypes,
            properties.map { it.build() },
            codecFactory,
            objectBuilderFactory ?: registryBuilder.objectBuilderStrategy.factory(kClass),
        )
    }
}

