package net.codesup.hardgraph.store.boot

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceSerializerFactory
import java.math.BigDecimal
import java.math.BigInteger

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
val defaultBuilder = ClassRegistry.build {
    valueClasses(CharArray::class, ByteArray::class, ShortArray::class, IntArray::class, LongArray::class, FloatArray::class, DoubleArray::class, BooleanArray::class, Array<Any>::class, ArrayList::class) {
        setSerializerFactory(InlineSequenceSerializerFactory())
        setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(kClass))
    }

    valueClass<BigDecimal> {
        encoder { context, value ->
            putInt(value.precision())
            putInt(value.scale())
            putBytes(value.unscaledValue().toByteArray())
        }
    }

    valueClass<BigInteger> {
        encoder { context,value ->
            putBytes(value.toByteArray())
        }
    }
}
