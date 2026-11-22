package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.codecs.CodecContext
import java.util.UUID
import net.codesup.hardgraph.objectio.codecs.Codec

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultReferenceElementCodec<P : Any, T : Any>(
    override val supportedElementLayout: ElementLayout<P, T>,
    private val declaredCodec: Codec<T>,
) : ElementCodec<P,T> {
    override fun encode(context: CodecContext, value: T?, sink: DataSink) {
        if (supportedElementLayout.typeRef.isNullable) {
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

    override fun decodeValue(context: CodecContext, source: DataSource): T? {
        val id = if (supportedElementLayout.typeRef.isNullable) source.getNullableUuid() else source.getUuid()
        return id?.let { context.loadReference(it, declaredCodec) }
    }
}
