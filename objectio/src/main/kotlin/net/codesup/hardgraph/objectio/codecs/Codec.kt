package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

/** Inline objects have no stored object ID. */
val inlineObjectId = UUID(0, 0)

/**
 * @author Mirko Klemm 2026-11-20
 *
 */

interface Codec<T:Any> {
    val supportedClassLayout: ClassLayout<T>
    val supportedElementLayout: ElementLayout<in T,*>? get() = null

    val supportedMapKeyType: TypeRef<out Any>? get() = null

    fun encode(context: CodecContext, value: T, sink: DataSink)
    fun decode(context: CodecContext, id: UUID, source: DataSource): T

    fun deriveRuntimeTypeCodec(context: CodecContext, runtimeClass: KClass<out T>): Codec<out T> =
        deriveRuntimeTypeCodec(context, context.classRegistry.layoutFor(runtimeClass).id)

    fun deriveRuntimeTypeCodec(context: CodecContext, typeId: UUID): Codec<out T> =
        if (typeId == supportedClassLayout.id) this
        else context.getRuntimeCodec(typeId, supportedClassLayout.kClass)

    /** Reads this class's encoded fields into the builder for the concrete object. */
    fun <Child : T> decodeProperties(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>)
}

internal fun <T : Any> Codec<T>.checkedValue(value: Any): T =
    supportedClassLayout.kClass.cast(value)

internal fun <T : Any> Codec<T>.encodeChecked(context: CodecContext, value: Any, sink: DataSink) {
    context.storeLayoutVersion(supportedClassLayout)
    encode(context, checkedValue(value), sink)
}
