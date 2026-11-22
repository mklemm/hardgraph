package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.primaryConstructor

class ClassRegistry internal constructor(
    val identityStrategy: IdentityStrategy,
    val objectBuilderStrategy: ObjectBuilderStrategy,
    val classes: List<ClassLayout<*>>,
) {
    companion object {
        fun build(block: ClassRegistryBuilder.() -> Unit): ClassRegistry {
            return ClassRegistryBuilder().apply(block).build()
        }

        fun fromData(data: ClassRegistryData): ClassRegistry {
            return ClassRegistry(
                Class.forName(data.identityStrategyName).kotlin.primaryConstructor?.call() as IdentityStrategy,
                Class.forName(data.objectBuilderStrategyName).kotlin.primaryConstructor?.call() as ObjectBuilderStrategy,
                data.classes.map { ClassLayout.fromData(it) }
            )
        }
    }
    private val byId = classes.associateBy { it.id }
    private val byClass = classes.associateBy { it.kClass }

    internal fun hasLayoutFor(kClass: KClass<out Any>): Boolean = byClass.containsKey(kClass)

    fun <T : Any> layoutFor(kClass: KClass<T>): ClassLayout<T> {
        val layout = requireNotNull(byClass[kClass]) { "Unregistered class ${kClass.qualifiedName}" }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }

    fun <T : Any> layoutFor(type: TypeRef<T>): ClassLayout<T> {
        val layout = requireNotNull(byId[type.typeId]) { "Unknown type ID ${type.typeId}" }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }
    internal fun <T : Any> runtimeLayoutFor(typeId: UUID, declaredClass: KClass<T>): ClassLayout<out T> {
        val layout = requireNotNull(byId[typeId]) { "Unknown encoded type ID $typeId" }
        require(layout.kClass.isSubclassOf(declaredClass)) {
            "Type ID $typeId resolves to ${layout.kClass.qualifiedName}, expected a subtype of ${declaredClass.qualifiedName}"
        }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<out T>
    }

    internal fun elementTypeFor(typeId: UUID, nullable: Boolean, kind: TypeKind): TypeRef<Any> {
        val isPrimitive = PrimitiveCodecs.classFor(typeId) != null
        require(isPrimitive == (kind == TypeKind.Primitive)) {
            "Sequence element type ID $typeId is incompatible with $kind"
        }
        require(isPrimitive || byId.containsKey(typeId)) { "Unknown sequence element type ID $typeId" }
        return TypeRef(typeId, nullable, kind)
    }
    fun data() = ClassRegistryData(identityStrategy::class.qualifiedName!!, objectBuilderStrategy::class.qualifiedName!!, classes.map { it.data() })

}

data class ClassRegistryData(
    val identityStrategyName: String,
    val objectBuilderStrategyName: String,
    val classes: List<ClassLayoutData<*>>,
)
