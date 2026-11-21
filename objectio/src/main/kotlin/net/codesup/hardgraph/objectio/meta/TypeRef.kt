package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.def.PrimitiveCodecs
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.jvm.jvmErasure

class TypeRef<T : Any> private constructor(
    val typeId: UUID,
    val isNullable: Boolean,
    val typeKind: TypeKind,
    val rawClass: KClass<out Any>,
) {
    companion object {
        internal fun <P : Any, T : Any> fromProperty(
            property: KProperty1<P, T?>,
            registry: ClassRegistryBuilder,
        ): TypeRef<T> {
            val type = property.returnType
            require(type.classifier !is KTypeParameter) { "Unsupported type $type for property ${property.name}" }
            return fromType(type, type.jvmErasure, registry)
        }

        internal fun fromElement(type: KType, registry: ClassRegistryBuilder): TypeRef<out Any> {
            require(type.classifier !is KTypeParameter) { "Unsupported inline sequence element type $type" }
            return fromCapturedType(type, type.jvmErasure, registry)
        }

        private fun <T : Any> fromCapturedType(type: KType, rawClass: KClass<T>, registry: ClassRegistryBuilder): TypeRef<T> =
            fromType(type, rawClass, registry)

        private fun <T : Any> fromType(type: KType, declaredClass: KClass<out Any>, registry: ClassRegistryBuilder): TypeRef<T> {
            val sequence = SequenceKind.forClass(declaredClass)
            val rawClass = if (sequence == SequenceKind.Array) SequenceKind.arrayClass else declaredClass
            val primitiveId = PrimitiveCodecs.idFor(rawClass)
            if (primitiveId != null) {
                return TypeRef(primitiveId, type.isMarkedNullable, TypeKind.Primitive, rawClass)
            }
            val builder = registry.getClassBuilder(rawClass)
            if (sequence != null) {
                require(builder.isValueClass != false) { "Inline sequence $type cannot be registered as a reference type" }
            }
            val kind = if (sequence != null || builder.isValueClass == true) TypeKind.ValueType else TypeKind.ReferenceType
            return TypeRef(builder.id, type.isMarkedNullable, kind, rawClass)
        }
    }
}

enum class TypeKind {
    Primitive,
    ValueType,
    ReferenceType,
}
