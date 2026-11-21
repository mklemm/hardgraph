package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import net.codesup.hardgraph.objectio.serializers.def.DefaultClassValueSerializerFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.declaredMemberProperties

class ClassLayoutBuilder<T : Any>(val registryBuilder: ClassRegistryBuilder, val id: UUID, val kClass: KClass<T>) {
    private val sequenceKind = SequenceKind.forClass(kClass)
    private val properties = (if (sequenceKind == null) kClass.declaredMemberProperties else emptyList()).map {
        PropertyLayoutBuilder(registryBuilder, it)
    }

    private var serializerFactory: SerializerFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    internal var isValueClass: Boolean? = null

    fun setSerializerFactory(factory: SerializerFactory<T>): ClassLayoutBuilder<T> {
        this.serializerFactory = factory
        return this
    }

    fun setObjectBuilderFactory(factory: ObjectBuilderFactory<T>): ClassLayoutBuilder<T> {
        this.objectBuilderFactory = factory
        return this
    }

    fun setValueClass(valueClass: Boolean): ClassLayoutBuilder<T> {
        this.isValueClass = valueClass
        return this
    }


    fun build(): ClassLayout<T> {
        val supertypes = if (sequenceKind == null) {
            kClass.supertypes.map { registryBuilder.supertypeLayout(kClass, it) }
        } else {
            emptyList()
        }
        return ClassLayout(
            id,
            kClass,
            kClass.isValue || isValueClass == true || (sequenceKind != null && isValueClass == null),
            supertypes,
            properties.map { it.build() },
            serializerFactory ?: DefaultClassValueSerializerFactory<T>(),
            objectBuilderFactory ?: registryBuilder.objectBuilderStrategy.factory(kClass),
        )
    }
}
