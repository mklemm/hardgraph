/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs.idFor
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.KVariance
import kotlin.reflect.jvm.jvmErasure

/**
 * Configures a property’s storage kind and overrides for nested generic arguments, including
 * hard and soft object references.
 */
class PropertyLayoutBuilder<P : Any, T : Any> internal constructor(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val owner: KClass<P>,
    val property: KProperty1<P, T?>,
    private val storedType: StoredTypeRef? = null,
) {
    /** Overrides the element's declared kind for this property. Null uses the declared kind. */
    var elementTypeKind: TypeKind? = null

    /** Overrides the map key's declared kind for this property. Null uses the declared kind. */
    var mapKeyTypeKind: TypeKind? = null

    /** Overrides the property kind. Null uses the declared kind. */
    var typeKind: TypeKind? = null

    /** Stores only the history UUID and resolves its latest visible revision when read. */
    fun softReference() {
        typeKind = TypeKind.SoftReferenceType
    }

    private val argumentKinds = mutableMapOf<List<Int>, TypeKind>()

    /** Overrides the kind at a zero-based path through the property's type arguments. */
    fun argumentTypeKind(kind: TypeKind, vararg path: Int) {
        require(path.isNotEmpty() && path.all { it >= 0 }) { "Expected a nonempty type argument path" }
        argumentKinds[path.toList()] = kind
    }

    fun build(): PropertyLayout<P, T> {
        val type = property.returnType
        val klass = type.jvmErasure
        val isMap = Map::class.java.isAssignableFrom(klass.java)
        if (elementTypeKind != null) {
            require(type.classifier is KClass<*> && idFor(klass) == null &&
                classRegistryBuilder.classLayoutBuilder(klass).propertyPayloadEncoding() is PayloadEncoding.Content) {
                "Element kind requires a content payload for property ${property.name}"
            }
        }
        require(mapKeyTypeKind == null || isMap) { "Map key kind requires a map property: ${property.name}" }

        val overrides = argumentKinds.toMutableMap()
        elementTypeKind?.let { overrides[listOf(if (isMap) 1 else 0)] = it }
        mapKeyTypeKind?.let { overrides[listOf(0)] = it }
        typeKind?.let { overrides[emptyList()] = it }
        val ref = buildTypeRef<T>(type, storedType, emptyList(), overrides)
        require(overrides.isEmpty()) { "Unknown type argument paths ${overrides.keys} for ${property.name}" }
        return PropertyLayout(property, ref, classRegistryBuilder.declarationType(owner, type, propertyType = ref))
    }

    private fun <V : Any> buildTypeRef(
        type: KType,
        stored: StoredTypeRef?,
        path: List<Int>,
        overrides: MutableMap<List<Int>, TypeKind>,
    ): TypeRef<V> {
        val kind = overrides.remove(path) ?: stored?.kind
        val classifier = type.classifier
        if (classifier is KTypeParameter) {
            val index = owner.typeParameters.indexOf(classifier)
            require(index >= 0) { "Unresolved type parameter $classifier for ${property.name} on ${owner.qualifiedName}" }
            return TypeRef(TypeRefTarget.Parameter(index), type.isMarkedNullable, kind)
        }

        require(classifier is KClass<*>) { "Unsupported type $type for ${property.name}" }
        val klass = type.jvmErasure
        val declared = classRegistryBuilder.createTypeRef(klass, type.isMarkedNullable)
        val storedArguments = stored?.arguments.orEmpty()
        val fixedArguments = fixedCollectionArgumentTypes(klass)
        val arguments = if (fixedArguments.isNotEmpty()) {
            fixedArguments.mapIndexed { index, argument ->
                buildTypeRef<Any>(argument, storedArguments.getOrNull(index), path + index, overrides)
            }
        } else {
            type.arguments.mapIndexed { index, projection ->
                val argument = projection.type
                // An in-projection gives a lower bound, which cannot select a codec for reading an element.
                if (argument == null || projection.variance == KVariance.IN) {
                    TypeRef<Any>(TypeRefTarget.Star, true, null)
                } else {
                    buildTypeRef<Any>(argument, storedArguments.getOrNull(index), path + index, overrides)
                }
            }
        }
        val ref = withKind(TypeRef<V>(declared.target, declared.isNullable, declared.typeKind, arguments), kind)
        return ref.copy(target = ref.target.forProperty(ref.typeKind))
    }

    private fun <V : Any> withKind(ref: TypeRef<V>, override: TypeKind?): TypeRef<V> {
        if (override == null) return ref
        require((override == TypeKind.Primitive) == (ref.typeKind == TypeKind.Primitive)) {
            "Type kind $override is incompatible with ${ref.typeId} for ${property.name}"
        }
        return ref.copy(typeKind = override)
    }
}

fun <T : Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { TypeRef(it, isNullable, TypeKind.Primitive) } ?: classLayoutBuilder(kClass).let {
        require(it.historicClassName == null) { "Current layout refers to read-only binding ${kClass.java.name}" }
        TypeRef(it.id, isNullable, it.typeKind)
    }
}
