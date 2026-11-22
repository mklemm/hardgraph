package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import java.util.*
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
class ClassLayout<T : Any>(val id: UUID, val kClass: KClass<T>, val kind: TypeKind, val isSequence: Boolean, val supertypes: List<ClassLayout<in T>>, val propertyLayouts: List<PropertyLayout<T, *>>, val codecFactory: CodecFactory<T>, val objectBuilderFactory: ObjectBuilderFactory<T>) {
    val isNotFinal: Boolean = !kClass.isFinal

    fun createCodec(codecContextBuilder: CodecContextBuilder) : Codec<T> {
        return codecFactory.createCodec(codecContextBuilder, this)
    }

    fun <E: Any> createSequenceCodec(codecContextBuilder: CodecContextBuilder, elementLayout: ElementLayout<T,E>) :Codec<T> {
        return codecFactory.createSequenceCodec(codecContextBuilder, this, elementLayout)
    }
}
