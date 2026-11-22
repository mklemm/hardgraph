package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.OverrideCodecFactory
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.findAnnotation

typealias Encoder<T> = DataSink.(SerializerContext, T) -> Unit
typealias Decoder<T> = DataSource.(SerializerContext, UUID) -> T

class ClassLayoutBuilder<T : Any>(val registryBuilder: ClassRegistryBuilder, val id: UUID, val kClass: KClass<T>) {

    private var serializerFactory: SerializerFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    internal var typeKind: TypeKind = if (kClass.isValue) TypeKind.ValueType else TypeKind.ReferenceType
    private var customEncoder: Encoder<T>? = null
    private var customDecoder: Decoder<T>? = null
    private var isSequence: Boolean = false

    fun setSerializerFactory(factory: SerializerFactory<T>): ClassLayoutBuilder<T> {
        this.serializerFactory = factory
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

    fun build(): ClassLayout<T> {
        val supertypes =
            kClass.supertypes.map { registryBuilder.supertypeLayout(kClass, it) }

        val properties = if(isSequence) emptyList() else kClass.declaredMemberProperties.map {
            val elementType = it.returnType.arguments.firstOrNull()?.type
            PropertyLayoutBuilder(registryBuilder,
                it,
                elementType?.classifier as? KClass<*>,
                elementType?.isMarkedNullable ?: false,
            )
        }


        val codecFactory = OverrideCodecFactory<T>(
            (serializerFactory ?: registryBuilder.serializerStrategy.factory(kClass)),
            customEncoder,
            customDecoder
        )
        return ClassLayout(
            id,
            kClass,
            typeKind,
            isSequence,
            supertypes,
            properties.map { it.build() },
            codecFactory,
            objectBuilderFactory ?: registryBuilder.objectBuilderStrategy.factory(kClass),
        )
    }
}

