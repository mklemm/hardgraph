package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.def.DefaultClassValueSerializerFactory
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.declaredMemberProperties

class ClassLayoutBuilder<T : Any>(val registryBuilder: ClassRegistryBuilder, val id: UUID, val kClass: KClass<T>) {
    private val properties = kClass.declaredMemberProperties.map {
        PropertyLayoutBuilder(registryBuilder, it)
    }

    private var serializerFactory: SerializerFactory<T> = DefaultClassValueSerializerFactory<T>()

    fun setSerializerFactory(factory: SerializerFactory<T>):ClassLayoutBuilder<T> {
        this.serializerFactory = factory
        return this
    }

    fun build(): ClassLayout<T> {
        val supertypes = kClass.supertypes.map { supertype ->
            val superClass = requireNotNull(supertype.classifier as? KClass<*>) {
                "Unsupported supertype $supertype for ${kClass.qualifiedName}"
            }
            registryBuilder.getClassBuilder(superClass).build()
        }
        return ClassLayout(
            id, kClass, supertypes, properties.map { it.build() }, serializerFactory
        )
    }
}
