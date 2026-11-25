package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import kotlin.reflect.KClass

/** Inline objects have no stored object ID. */
val inlineObjectId = VersionId(java.util.UUID(0, 0))

interface Codec<T : Any> {
    val valueClass: KClass<T>

    fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>> = emptyList())
    fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>> = emptyList()): T
}

/** Encodes and decodes a non-null value payload. */
interface ValueCodec<T : Any> : Codec<T>

/** A value codec registered for a concrete class layout version. */
interface ClassValueCodec<T : Any> : ValueCodec<T> {
    val supportedClassLayout: ClassLayout<T>
    override val valueClass: KClass<T> get() = supportedClassLayout.kClass

    fun <Child : T> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>> = emptyList(),
    ) {
        error("Codec for ${valueClass.qualifiedName} does not decode into an existing builder")
    }
}
