package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

class CodecRegistry internal constructor(private val entries: Map<UUID, ClassValueCodec<*>>) {
    fun <T : Any> find(layout: ClassLayout<T>): ClassValueCodec<T>? = entries.findCodec(layout)

    internal fun <T : Any> requireCodec(layout: ClassLayout<T>): ClassValueCodec<T> =
        checkNotNull(find(layout)) { "No prebuilt codec for layout ${layout.id} (${layout.kClass.qualifiedName})" }
}

internal fun <T : Any> Map<UUID, ClassValueCodec<*>>.findCodec(layout: ClassLayout<T>): ClassValueCodec<T>? {
    val codec = this[layout.id] ?: return null
    require(codec.supportedClassLayout.kClass == layout.kClass) {
        "Codec for type ID ${layout.id} does not match ${layout.kClass.qualifiedName}"
    }
    @Suppress("UNCHECKED_CAST")
    return codec as ClassValueCodec<T>
}
