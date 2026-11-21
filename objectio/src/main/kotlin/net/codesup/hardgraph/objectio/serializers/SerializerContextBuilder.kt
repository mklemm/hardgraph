package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.SequencePropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore

class SerializerContextBuilder(val classRegistry: ClassRegistry) {
    private val serializers = SerializerRegistry()

    fun <T : Any> getOrCreateSerializer(classLayout: ClassLayout<T>): Serializer<T> =
        serializers.getOrCreate(classLayout) { classLayout.createSerializer(this) }

    fun <T : Any> getOrCreateSerializer(type: TypeRef<T>): Serializer<T> =
        getOrCreateSerializer(classRegistry.layoutFor(type))

    internal fun <T : Any> createSequenceSerializer(type: TypeRef<T>, sequence: SequencePropertyLayout<T>): Serializer<T> {
        val layout = classRegistry.layoutFor(type)
        // Bind per property since the raw container layout is shared across element types.
        val serializer = layout.serializerFactory.createSequenceSerializer(this, layout, sequence)
        require(serializer.supportedClassLayout.id == layout.id &&
            serializer.supportedClassLayout.kClass == layout.kClass) {
            "Sequence serializer factory returned a serializer for a different layout than ${layout.id}"
        }
        return serializer
    }

    fun build(store: ObjectStore): SerializerContext =
        SerializerContext(classRegistry, serializers.snapshot(), store)
}
