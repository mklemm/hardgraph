package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import java.util.UUID
import kotlin.reflect.KClass

internal class MapClassValueCodec<C : Any, K : Any, V : Any>(
    override val supportedClassLayout: ClassLayout<C>,
    private val keyCodec: ElementCodec<in C, K>,
    private val valueCodec: ElementCodec<in C, V>,
) : Codec<C> {
    override val supportedElementLayout: ElementLayout<in C, V> get() = valueCodec.supportedElementLayout
    override val supportedMapKeyType get() = keyCodec.supportedElementLayout.typeRef

    override fun deriveRuntimeTypeCodec(context: CodecContext, runtimeClass: KClass<out C>): Codec<out C> {
        // Use the structural Map layout for unregistered implementations such as emptyMap().
        if (supportedClassLayout.kClass == Map::class &&
            Map::class.java.isAssignableFrom(runtimeClass.java) &&
            !context.classRegistry.hasLayoutFor(runtimeClass)
        ) return this
        return super.deriveRuntimeTypeCodec(context, runtimeClass)
    }

    override fun deriveRuntimeTypeCodec(context: CodecContext, typeId: UUID): Codec<out C> {
        if (typeId == supportedClassLayout.id) return this
        val layout = context.classRegistry.runtimeLayoutFor(typeId, supportedClassLayout.kClass)
        /* Derived sequence and map codecs are transient and won't be cached, so no need to call the builder here */
        return MapClassValueCodec(layout, keyCodec, valueCodec)
    }

    @Suppress("UNCHECKED_CAST")
    override fun encode(context: CodecContext, value: C, sink: DataSink) {
        require(value is Map<*, *>) { "Expected a map, got ${value::class.qualifiedName}" }
        sink.writeSequence(value.entries) { entry ->
            /* No need to call KClass.cast() here, since it will only throw a ClassCastException which will happen anyway later on */
            keyCodec.encode(context, entry.key as K?, sink)
            valueCodec.encode(context, entry.value as V?, sink)
        }
    }

    override fun decode(context: CodecContext, id: UUID, source: DataSource): C = context.withLoadTracker {
        val objectBuilder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
        decodeProperties(context, source, objectBuilder)
        objectBuilder.build()
    }

    override fun <Child : C> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
    ) {
        source.readSequence {
            objectBuilder.mapEntry(keyCodec.decodeValue(context, source), valueCodec.decodeValue(context, source))
        }
    }
}
