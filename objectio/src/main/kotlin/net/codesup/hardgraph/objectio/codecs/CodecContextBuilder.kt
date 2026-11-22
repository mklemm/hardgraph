package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore

class CodecContextBuilder internal constructor(
    val classRegistry: ClassRegistry,
    private val codecs: CodecRegistry,
) {
    constructor(classRegistry: ClassRegistry) : this(classRegistry, CodecRegistry())

    fun <T : Any> getOrCreateCodec(classLayout: ClassLayout<T>): Codec<T> =
        codecs.getOrCreate(classLayout) { classLayout.createCodec(this) }

    fun <T : Any> getOrCreateCodec(type: TypeRef<T>): Codec<T> =
        getOrCreateCodec(classRegistry.layoutFor(type))

    internal fun <T : Any, E: Any> createSequenceCodec(type: TypeRef<T>, elementType: TypeRef<E>): Codec<T> {
        return createSequenceCodec(classRegistry.layoutFor(type), elementType)
    }

    internal fun <T : Any, E : Any> createSequenceCodec(layout: ClassLayout<T>, elementType: TypeRef<E>): Codec<T> {
        require(layout.isSequence) { "${layout.kClass.qualifiedName} is not a sequence type" }
        val elementLayout = ElementLayout<T,E>(elementType)
        // Bind per property since the raw container layout is shared across element types.
        val codec = layout.codecFactory.createSequenceCodec(this, layout, elementLayout)
        require(codec.supportedClassLayout.id == layout.id &&
            codec.supportedClassLayout.kClass == layout.kClass) {
            "Sequence codec factory returned a codec for a different layout than ${layout.id}"
        }
        return codec
    }

    internal fun <T : Any, K : Any, V : Any> createMapCodec(
        layout: ClassLayout<T>, key: TypeRef<K>, value: TypeRef<V>,
    ): Codec<T> {
        require(layout.isSequence && Map::class.java.isAssignableFrom(layout.kClass.java)) {
            "${layout.kClass.qualifiedName} is not a map layout"
        }
        val codec = layout.codecFactory.createMapCodec(this, layout, ElementLayout(key), ElementLayout(value))
        require(codec.supportedClassLayout.id == layout.id && codec.supportedClassLayout.kClass == layout.kClass) {
            "Map codec factory returned a codec for a different layout than ${layout.id}"
        }
        return codec
    }

    fun build(store: ObjectStore): CodecContext =
        CodecContext(classRegistry, codecs.snapshot(), store)
}
