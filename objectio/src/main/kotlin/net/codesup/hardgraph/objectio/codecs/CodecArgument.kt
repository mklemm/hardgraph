package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.ClassLayout

/** A value delegate and its type information for one codec call. */
data class CodecArgument<T : Any>(
    val type: TypeRef<T>,
    val codec: ValueCodec<T>,
    val arguments: List<CodecArgument<*>> = emptyList(),
)


internal fun <T : Any> CodecArgument<T>.classLayout(): ClassLayout<T> {
    val classCodec = checkNotNull(codec as? ClassValueCodec<T>) {
        "No class layout for ${codec.valueClass.qualifiedName}"
    }
    return classCodec.supportedClassLayout
}
