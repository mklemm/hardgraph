package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

internal class SerializerRegistry(
    private val entries: MutableMap<UUID, Serializer<*>> = mutableMapOf(),
) {
    fun snapshot(): SerializerRegistry = SerializerRegistry(entries.toMutableMap())

    fun <T : Any> getOrCreate(layout: ClassLayout<T>, create: () -> Serializer<T>): Serializer<T> {
        find(layout)?.let { return it }
        val serializer = create()
        require(serializer.supportedClassLayout.id == layout.id &&
            serializer.supportedClassLayout.kClass == layout.kClass) {
            "Serializer factory returned a serializer for a different layout than ${layout.id}"
        }
        entries[layout.id] = serializer
        return serializer
    }

    fun <T : Any> find(layout: ClassLayout<T>): Serializer<T>? {
        val serializer = entries[layout.id] ?: return null
        require(serializer.supportedClassLayout.id == layout.id && serializer.supportedClassLayout.kClass == layout.kClass) {
            "Serializer for type ID ${layout.id} does not match ${layout.kClass.qualifiedName}"
        }
        @Suppress("UNCHECKED_CAST")
        return serializer as Serializer<T>
    }
}
