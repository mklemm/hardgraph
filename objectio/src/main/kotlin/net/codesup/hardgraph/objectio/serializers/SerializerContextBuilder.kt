package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore

class SerializerContextBuilder internal constructor(
    val classRegistry: ClassRegistry,
    private val serializers: SerializerRegistry,
) {
    constructor(classRegistry: ClassRegistry) : this(classRegistry, SerializerRegistry())

    fun <T : Any> getOrCreateSerializer(classLayout: ClassLayout<T>): Serializer<T> =
        serializers.getOrCreate(classLayout) { classLayout.createSerializer(this) }

    fun <T : Any> getOrCreateSerializer(type: TypeRef<T>): Serializer<T> =
        getOrCreateSerializer(classRegistry.layoutFor(type))

    internal fun <T : Any, E: Any> createSequenceSerializer(type: TypeRef<T>, elementType: TypeRef<E>): Serializer<T> {
        return createSequenceSerializer(classRegistry.layoutFor(type), elementType)
    }

    internal fun <T : Any, E : Any> createSequenceSerializer(layout: ClassLayout<T>, elementType: TypeRef<E>): Serializer<T> {
        require(layout.isSequence) { "${layout.kClass.qualifiedName} is not a sequence type" }
        val elementLayout = ElementLayout<T,E>(elementType)
        // Bind per property since the raw container layout is shared across element types.
        val serializer = layout.serializerFactory.createSequenceSerializer(this, layout, elementLayout)
        require(serializer.supportedClassLayout.id == layout.id &&
            serializer.supportedClassLayout.kClass == layout.kClass) {
            "Sequence serializer factory returned a serializer for a different layout than ${layout.id}"
        }
        return serializer
    }

    fun build(store: ObjectStore): SerializerContext =
        SerializerContext(classRegistry, serializers.snapshot(), store)
}
