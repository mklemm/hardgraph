package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.primaryConstructor

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
class ClassLayout<T : Any>(val id: UUID, val kClass: KClass<T>, val kind: TypeKind, val isSequence: Boolean, val propertyLayouts: List<PropertyLayout<T, *>>, val codecFactory: CodecFactory<T>, val objectBuilderFactory: ObjectBuilderFactory<T>) {
    val isNotFinal: Boolean = !kClass.isFinal

    fun createCodec(codecContextBuilder: CodecContextBuilder) : Codec<T> {
        return codecFactory.createCodec(codecContextBuilder, this)
    }

    fun <E: Any> createSequenceCodec(codecContextBuilder: CodecContextBuilder, elementLayout: ElementLayout<T,E>) :Codec<T> {
        return codecFactory.createSequenceCodec(codecContextBuilder, this, elementLayout)
    }

    fun data() = ClassLayoutData(id, kClass.qualifiedName!!, kind, isSequence, propertyLayouts.map { it.data() }, codecFactory::class.qualifiedName!!, objectBuilderFactory::class.qualifiedName!!)
    companion object {
        fun <T : Any> fromData(data: ClassLayoutData<T>): ClassLayout<T> {
            val cls = Class.forName(data.kClassName).kotlin as KClass<T>
            return ClassLayout<T> (
                data.id,
                cls,
                data.kind,
                data.isSequence,
                data.propertyLayouts.map { PropertyLayout.fromData(cls, it) },
                Class.forName(data.codecFactoryName).kotlin.primaryConstructor?.call() as CodecFactory<T>,
                Class.forName(data.objectBuilderFactoryName).kotlin.primaryConstructor?.call() as ObjectBuilderFactory<T>,
            )
        }
    }
}

data class ClassLayoutData<T: Any>(
    val id: UUID,
    val kClassName: String,
    val kind: TypeKind,
    val isSequence: Boolean,
    val propertyLayouts: List<PropertyLayoutData<T, *>>,
    val codecFactoryName: String,
    val objectBuilderFactoryName: String,
)
