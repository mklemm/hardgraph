package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import java.util.*
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
class ClassLayout<T : Any>(
    val id: UUID,
    val kClass: KClass<T>,
    val kind: TypeKind,
    val isSequence: Boolean,
    val propertyLayouts: List<PropertyLayout<T, *>>,
    val codecFactory: CodecFactory<T>,
    val objectBuilderFactory: ObjectBuilderFactory<T>,
    val storedVersion: ClassLayoutVersion?
) {
    val isNotFinal: Boolean = !kClass.isFinal

    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder): Codec<T> {
        return codecFactory.createCodec(codecRegistryBuilder, this)
    }

    fun <E : Any> createSequenceCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        elementLayout: ElementLayout<T, E>
    ): Codec<T> {
        return codecFactory.createSequenceCodec(codecRegistryBuilder, this, elementLayout)
    }

    internal fun toStoredVersion() = if (storedVersion == null) {
        ClassLayoutVersion(id, storedLayout())
    } else storedLayout().let { currentLayout ->
        if (storedVersion.layout == currentLayout)
            storedVersion
        else
            ClassLayoutVersion(UUID.randomUUID(), currentLayout)
    }

    private fun storedLayout() = StoredClassLayout(
        kClass.java.name,
        propertyLayouts.map {
            it.toStoreVersion()
        }
    )

}
