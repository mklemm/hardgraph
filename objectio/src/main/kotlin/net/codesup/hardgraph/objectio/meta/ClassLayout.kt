package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import net.codesup.hardgraph.objectio.store.toTypeRef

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
    val updatedVersion: StoredClassLayout?,
    internal val fixedCollectionArguments: List<TypeRef<*>> = emptyList(),
) {
    val isNotFinal: Boolean = !kClass.isFinal && !kClass.java.isEnum

    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder): ClassValueCodec<T> =
        codecFactory.createCodec(codecRegistryBuilder, this)

    internal fun historicalLayout(version: StoredClassLayout): ClassLayout<T> {
        val properties = kClass.memberProperties.associateBy { it.name }
        val historicalProperties = version.layout.propertyLayouts.map { stored ->
            val property = requireNotNull(properties[stored.name]) {
                "Layout ${version.id} refers to missing property ${version.layout.className}.${stored.name}"
            }
            historicalProperty(property, stored)
        }
        return ClassLayout(
            version.id, kClass, kind, isSequence, historicalProperties,
            codecFactory, objectBuilderFactory, identityManager, null, fixedCollectionArguments,
        )
    }

    private fun <V : Any> historicalProperty(
        property: KProperty1<T, V?>,
        stored: StoredPropertyLayout,
    ): PropertyLayout<T, V> = PropertyLayout(property, stored.type.toTypeRef())
}

// An enum entry with a class body may have a JVM subclass of its declaring enum.
internal fun Any.storedObjectClass(): KClass<out Any> =
    if (this is Enum<*>) declaringJavaClass.kotlin else this::class
