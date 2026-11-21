package net.codesup.hardgraph.objectio.meta

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.KVariance
import kotlin.reflect.full.cast
import kotlin.reflect.jvm.jvmErasure

/** The synthetic contents property of an inline container, bound at the owning property. */
class SequencePropertyLayout<C : Any> internal constructor(
    internal val element: SequenceElementLayout<out Any>,
    internal val declaredClass: KClass<out Any>,
    private val kind: SequenceKind,
    internal val componentType: Class<out Any>?,
) {
    val elementType: TypeRef<out Any> get() = element.type

    internal fun elementsOf(value: Any): List<Any?> = kind.elementsOf(value)

    internal companion object {
        fun <C : Any> fromType(type: KType, registry: ClassRegistryBuilder): SequencePropertyLayout<C>? {
            val declaredClass = type.jvmErasure
            val kind = SequenceKind.forClass(declaredClass) ?: return null
            val argument = type.arguments.singleOrNull()
            val element = requireNotNull(argument?.type) { "Inline sequence $type requires a declared element type" }
            require(argument.variance != KVariance.IN) { "Inline sequence $type requires a readable element type" }
            return SequencePropertyLayout(
                bindElement(TypeRef.fromElement(element, registry), element, registry),
                declaredClass,
                kind,
                if (kind == SequenceKind.Array) declaredClass.java.componentType else null,
            )
        }

        private fun <E : Any> bindElement(
            type: TypeRef<E>,
            reflectedType: KType,
            registry: ClassRegistryBuilder,
        ): SequenceElementLayout<E> = SequenceElementLayout(type, fromType(reflectedType, registry))
    }
}

internal class SequenceElementLayout<E : Any>(
    val type: TypeRef<E>,
    val sequence: SequencePropertyLayout<E>?,
)

internal enum class SequenceKind {
    Array,
    ArrayList;

    fun elementsOf(value: Any): List<Any?> = when (this) {
        Array -> arrayClass.cast(value).asList()
        ArrayList -> java.util.ArrayList::class.cast(value)
    }

    companion object {
        val arrayClass = arrayOfNulls<Any>(0)::class

        fun forClass(kClass: KClass<out Any>): SequenceKind? {
            val javaClass = kClass.java
            return when {
                javaClass.isArray && !javaClass.componentType.isPrimitive -> Array
                javaClass == java.util.ArrayList::class.java -> ArrayList
                else -> null
            }
        }
    }
}
