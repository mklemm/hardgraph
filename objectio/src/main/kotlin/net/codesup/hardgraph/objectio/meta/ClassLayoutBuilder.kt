package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import net.codesup.hardgraph.objectio.serializers.def.DefaultClassValueSerializerFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.declaredMemberProperties

class ClassLayoutBuilder<T : Any>(val registryBuilder: ClassRegistryBuilder, val id: UUID, val kClass: KClass<T>) {
    private val properties = kClass.declaredMemberProperties.map {
        PropertyLayoutBuilder(registryBuilder, it)
    }

    private var serializerFactory: SerializerFactory<T>? = null
    private var objectBuilderFactory: ObjectBuilderFactory<T>? = null
    internal var isValueClass: Boolean = false

    fun setSerializerFactory(factory: SerializerFactory<T>): ClassLayoutBuilder<T> {
        this.serializerFactory = factory
        return this
    }

    fun setObjectBuilderFactory(factory: ObjectBuilderFactory<T>): ClassLayoutBuilder<T> {
        this.objectBuilderFactory = factory
        return this
    }

    fun isValueClass(valueClass: Boolean): ClassLayoutBuilder<T> {
        this.isValueClass = valueClass
        return this
    }


    fun build(): ClassLayout<T> {
        val supertypes = kClass.supertypes.map { registryBuilder.supertypeLayout(kClass, it) }

        return ClassLayout(
            id,
            kClass,
            kClass.isValue || this.isValueClass,
            supertypes,
            properties.map { it.build() },
            serializerFactory ?: DefaultClassValueSerializerFactory<T>(),
            objectBuilderFactory ?: registryBuilder.objectBuilderStrategy.factory(kClass),
        )
    }
}
