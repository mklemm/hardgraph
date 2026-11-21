package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.serializers.def.primitiveTypeIds
import java.util.UUID
import kotlin.reflect.KClass

class ClassRegistryBuilder(val identityStrategy: IdentityStrategy) {
    private val classes = mutableMapOf<KClass<*>, ClassLayoutBuilder<*>>()

    internal fun getClassBuilder(kClass: KClass<*>): ClassLayoutBuilder<*> =
        classes.getOrPut(kClass) { ClassLayoutBuilder(this, UUID.randomUUID(), kClass) }

    internal fun <T : Any> createTypeRef(kClass: KClass<*>, isNullable: Boolean): TypeRef<T> {
        val primitiveId = primitiveTypeIds[kClass]
        return TypeRef(primitiveId ?: getClassBuilder(kClass).id, isNullable, primitiveId != null)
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
        return ClassRegistry(identityStrategy, layouts)
    }

}
