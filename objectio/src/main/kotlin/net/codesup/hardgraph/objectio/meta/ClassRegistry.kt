package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderStrategy
import java.util.UUID
import kotlin.reflect.KClass

class ClassRegistry internal constructor(
    val identityStrategy: IdentityStrategy,
    val objectBuilderStrategy: ObjectBuilderStrategy,
    classes: List<ClassLayout<*>>,
) {
    companion object {
        fun builder(block: ClassRegistryBuilder.() -> Unit): ClassRegistry {
            return ClassRegistryBuilder().apply(block).build()
        }
    }
    private val byId = classes.associateBy { it.id }
    private val byClass = classes.associateBy { it.kClass }
    private val byName = classes.associateBy { it.kClass.qualifiedName }

    fun typeIdForName(name: String): UUID? = byName[name]?.id

    fun <T : Any> layoutFor(kClass: KClass<T>): ClassLayout<T> {
        val layout = requireNotNull(byClass[kClass]) { "Unregistered class ${kClass.qualifiedName}" }
        check(layout.kClass == kClass)
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }

    fun <T : Any> layoutFor(type: TypeRef<T>): ClassLayout<T> {
        val layout = requireNotNull(byId[type.typeId]) { "Unknown type ID ${type.typeId}" }
        require(layout.kClass == type.rawClass) {
            "Type ID ${type.typeId} resolves to ${layout.kClass.qualifiedName}, expected ${type.rawClass.qualifiedName}"
        }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }
}
