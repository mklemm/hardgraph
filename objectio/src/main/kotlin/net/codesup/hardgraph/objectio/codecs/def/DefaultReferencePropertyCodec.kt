package net.codesup.hardgraph.objectio.codecs.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.codecs.Codec
import java.util.UUID
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultReferencePropertyCodec<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    private val declaredClassCodec: Codec<T>,
) : PropertyCodec<P> {
    override fun encode(context: CodecContext, parentValue: P, sink: DataSink) {
        val value = propertyLayout.prop.get(parentValue)
        if (propertyLayout.typeRef.isNullable) {
            sink.putNullableUuid(value?.let { referenceFor(context, it) })
        } else {
            val nonNullValue = requireNotNull(value) {
                "Attempting to write null value on non-null property ${propertyLayout.prop.name}"
            }
            sink.putUuid(referenceFor(context, nonNullValue))
        }
    }

    private fun referenceFor(context: CodecContext, value: T): UUID {
        require(declaredClassCodec.supportedClassLayout.kClass.isInstance(value)) {
            "Incompatible value for property ${propertyLayout.prop.name}. " +
                "Expected ${declaredClassCodec.supportedClassLayout.kClass.qualifiedName}, got ${value::class.qualifiedName}"
        }
        val codec = declaredClassCodec.deriveRuntimeTypeCodec(context, value::class)
        return context.storeOrReferenceChecked(value, codec)
    }

    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val id = if (propertyLayout.typeRef.isNullable) source.getNullableUuid() else source.getUuid()
        objectBuilder.propertyValue(propertyLayout, id?.let { context.loadReference(it, declaredClassCodec) })
    }
}
