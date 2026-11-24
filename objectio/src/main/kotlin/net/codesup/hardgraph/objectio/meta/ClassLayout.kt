package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import net.codesup.hardgraph.objectio.store.StoredTypeRef

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
class ClassLayout<T : Any>(
    val id: UUID,
    val kClass: KClass<T>,
    val kind: TypeKind,
    val isSequence: Boolean,
    val propertyLayouts: List<PropertyLayout<T, *>>,
    val codecFactory: CodecFactory<T>,
    val objectBuilderFactory: ObjectBuilderFactory<T>,
    val identityManager: IdentityManager<T>,
    val updatedVersion: ClassLayoutVersion?
) {
    val isNotFinal: Boolean = !kClass.isFinal

    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder): Codec<T> {
        return codecFactory.createCodec(codecRegistryBuilder, this)
    }

    fun <E : Any> createSequenceCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        elementLayout: ElementLayout<T, E>
    ): Codec<T> {
        return codecFactory.createSequenceCodec(codecRegistryBuilder, this, elementLayout)
    }

    internal fun historicalLayout(version: ClassLayoutVersion): ClassLayout<T> {
        val properties = kClass.memberProperties.associateBy { it.name }
        val historicalProperties = version.layout.propertyLayouts.map { stored ->
            val property = requireNotNull(properties[stored.name]) {
                "Layout ${version.id} refers to missing property ${version.layout.className}.${stored.name}"
            }
            historicalProperty(property, stored)
        }
        return ClassLayout(
            version.id, kClass, kind, isSequence, historicalProperties,
            codecFactory, objectBuilderFactory, identityManager, null,
        )
    }

    private fun <V : Any> historicalProperty(
        property: KProperty1<T, V?>,
        stored: StoredPropertyLayout,
    ): PropertyLayout<T, V> = PropertyLayout(
        property, stored.type.toTypeRef<V>(),
        stored.elementType?.toTypeRef<Any>(), stored.mapKeyType?.toTypeRef<Any>(),
    )
}

private fun <T : Any> StoredTypeRef.toTypeRef(): TypeRef<T> = TypeRef(typeId, isNullable, kind)
