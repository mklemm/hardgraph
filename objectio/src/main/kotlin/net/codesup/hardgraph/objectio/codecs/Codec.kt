package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import kotlin.reflect.KClass

/** Inline objects have no stored object ID. */
val inlineObjectId = VersionId(java.util.UUID(0, 0))

interface Codec<T : Any> {
    val valueClass: KClass<T>

    fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>> = emptyList())
    fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>> = emptyList()): T
}
