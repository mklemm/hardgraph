package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.def.ReferenceTableIdentityStrategy
import net.codesup.hardgraph.objectio.serializers.def.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.def.primitiveTypeIds
import java.util.Objects
import java.util.UUID
import kotlin.reflect.KClass

class ClassRegistryBuilder() {
    private val classes = mutableMapOf<KClass<*>, ClassLayoutBuilder<*>>()

    private var identityStrategy: IdentityStrategy = ReferenceTableIdentityStrategy()
    internal var objectBuilderStrategy: ObjectBuilderStrategy = ValueConstructorObjectBuilderStrategy()

    internal fun getClassBuilder(kClass: KClass<*>): ClassLayoutBuilder<*> =
        classes.getOrPut(kClass) { ClassLayoutBuilder(this, UUID.randomUUID(), kClass) }

    internal fun <T : Any> createTypeRef(kClass: KClass<*>, isNullable: Boolean): TypeRef<T> {
        val primitiveId = primitiveTypeIds[kClass]
        return TypeRef(primitiveId ?: getClassBuilder(kClass).id, isNullable, primitiveId != null)
    }

    fun identityStrategy(identityStrategy: IdentityStrategy): ClassRegistryBuilder {
        this.identityStrategy = identityStrategy
        return this
    }

    fun objectBuilderStrategy(objectBuilderStrategy: ObjectBuilderStrategy): ClassRegistryBuilder {
        this.objectBuilderStrategy = objectBuilderStrategy
        return this
    }

    fun addClass(kClass: KClass<*>): ClassRegistryBuilder {
        getClassBuilder(kClass)
        return this
    }

    fun build(): ClassRegistry {
        val layouts = mutableListOf<ClassLayout<*>>()
        while (layouts.size < classes.size) {
            // Building a layout can register additional classes through its properties or supertypes.
            val pending = classes.values.drop(layouts.size)
            pending.mapTo(layouts) { it.build() }
        }
        return ClassRegistry(identityStrategy, objectBuilderStrategy, layouts)
    }

}
