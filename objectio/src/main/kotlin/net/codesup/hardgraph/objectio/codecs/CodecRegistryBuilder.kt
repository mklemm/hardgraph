package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import java.util.UUID

/** Builds base codecs during registry initialization. */
class CodecRegistryBuilder internal constructor(val classRegistry: ClassRegistry) {
    private val entries = mutableMapOf<UUID, ClassValueCodec<*>>()
    private val constructing = mutableSetOf<UUID>()
    private var finished = false

    fun <T : Any> getOrCreateCodec(layout: ClassLayout<T>): ClassValueCodec<T> {
        entries.findCodec(layout)?.let { return it }
        check(!finished) { "The codec registry has already been built" }
        check(constructing.add(layout.id)) { "Recursive codec construction for ${layout.id}" }
        try {
            val codec = layout.createCodec(this)
            require(codec.supportedClassLayout.id == layout.id && codec.valueClass == layout.kClass) {
                "Codec factory returned a codec for a different layout than ${layout.id}"
            }
            entries[layout.id] = codec
            return codec
        } finally {
            constructing.remove(layout.id)
        }
    }

    internal fun build(): CodecRegistry {
        classRegistry.layoutsForCodecs().forEach { getOrCreateCodec(it) }
        finished = true
        return CodecRegistry(entries.toMap())
    }
}
