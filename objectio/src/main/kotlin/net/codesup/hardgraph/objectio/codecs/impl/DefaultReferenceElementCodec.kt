package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecContext
import java.util.UUID
import net.codesup.hardgraph.objectio.codecs.Codec

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultReferenceElementCodec<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    private val declaredCodec: Codec<T>,
) : ElementCodec<P,T> {
    override fun encode(context: CodecContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.putNullableUuid(value?.let { referenceFor(context, it) })
        } else {
            val nonNullValue = requireNotNull(value) {
                "Attempting to write null value on non-null collection element"
            }
            sink.putUuid(referenceFor(context, nonNullValue))
        }
    }

    private fun referenceFor(context: CodecContext, value: T): UUID {
        val declaredClass = declaredCodec.supportedClassLayout.kClass
        require(declaredClass.isInstance(value)) {
            "Incompatible value for collection element. " +
                "Expected ${declaredClass.qualifiedName}, got ${value::class.qualifiedName}"
        }
        val codec = declaredCodec.deriveRuntimeTypeCodec(context, value::class)
        return context.storeOrReferenceChecked(value, codec)
    }

    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val id = if (layout.typeRef.isNullable) source.getNullableUuid() else source.getUuid()
        objectBuilder.elementValue(layout, id?.let { context.loadReference(it, declaredCodec) })
    }
}
