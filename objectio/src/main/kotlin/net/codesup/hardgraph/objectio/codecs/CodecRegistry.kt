package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

internal class CodecRegistry(
    private val entries: MutableMap<UUID, Codec<*>> = mutableMapOf(),
) {
    fun snapshot(): CodecRegistry = CodecRegistry(entries.toMutableMap())

    fun <T : Any> getOrCreate(layout: ClassLayout<T>, create: () -> Codec<T>): Codec<T> {
        find(layout)?.let { return it }
        val codec = create()
        require(codec.supportedClassLayout.id == layout.id &&
            codec.supportedClassLayout.kClass == layout.kClass) {
            "Codec factory returned a codec for a different layout than ${layout.id}"
        }
        entries[layout.id] = codec
        return codec
    }

    fun <T : Any> find(layout: ClassLayout<T>): Codec<T>? {
        val codec = entries[layout.id] ?: return null
        require(codec.supportedClassLayout.id == layout.id && codec.supportedClassLayout.kClass == layout.kClass) {
            "Codec for type ID ${layout.id} does not match ${layout.kClass.qualifiedName}"
        }
        @Suppress("UNCHECKED_CAST")
        return codec as Codec<T>
    }
}
