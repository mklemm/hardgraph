package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.def.PrimitiveCodecs
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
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
            val rawClass = type.jvmErasure
            val primitiveId = PrimitiveCodecs.idFor(rawClass)
            if (primitiveId != null) {
                return TypeRef(primitiveId, type.isMarkedNullable, TypeKind.Primitive, rawClass)
            }
            val builder = registry.getClassBuilder(rawClass)
            val kind = if (builder.isValueClass) TypeKind.ValueType else TypeKind.ReferenceType
            return TypeRef(builder.id, type.isMarkedNullable, kind, rawClass)
        }
    }
}

enum class TypeKind {
    Primitive,
    ValueType,
    ReferenceType,
}
