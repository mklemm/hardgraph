/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs.idFor
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import net.codesup.hardgraph.core.meta.persistent.toTypeRef

/**
 * Configures a property’s storage kind and overrides for nested generic arguments, including
 * hard and soft object references.
 *
 * @property property Reflected declaration whose wire binding and rename history this builder configures.
 */
class PropertyLayoutBuilder<P : Any, T : Any> internal constructor(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val owner: KClass<P>,
    val property: KProperty1<P, T?>,
    private val predecessor: StoredClassLayout?,
    private val newLocalId: UUID,
) {
    private val edge = TypeRefLayoutBuilder()

    private var previousName: String? = null

    /** Carries the predecessor declaration's identity and wire configuration into this property. */
    fun renamedFrom(name: String) {
        require(name.isNotBlank()) { "Expected a predecessor name for ${owner.java.name}.${property.name}" }
        require(previousName == null || previousName == name) { "Conflicting rename hints for $property" }
        previousName = name
    }

    /** Applies [configure] to the property's wire type and its nested type arguments. */
    fun type(configure: TypeRefLayoutBuilder.() -> Unit) = edge.configure()

    /** Storage-kind override for the property itself, or null to keep its inferred or stored rule. */
    var typeKind: TypeKind?
        get() = edge.typeKind
        set(value) { edge.typeKind = value }

    /** Stores the target's history ID and resolves it to the latest visible revision when reading. */
    fun softReference() = edge.softReference()

    /** Shorthand for configuring a kind at a nested argument path. */
    fun kind(kind: TypeKind, vararg path: Int) = edge.kind(kind, *path)

    /** Overrides a nested argument. At least one zero-based type argument index is required. */
    fun argumentTypeKind(kind: TypeKind, vararg path: Int) {
        require(path.isNotEmpty()) { "Expected a nonempty type argument path" }
        kind(kind, *path)
    }

    /**
     * Resolves the property's wire type, declared type and stable identity against the predecessor layout,
     * if present.
     */
    fun build(): PropertyLayout<P, T> {
        val fields = predecessor?.layout?.propertyLayouts.orEmpty()
        val current = fields.singleOrNull { it.name == property.name }
        val stored = previousName?.let { name ->
            val previous = fields.singleOrNull { it.name == name }
            require(predecessor == null || previous != null || current?.previousName == name) {
                "Unknown predecessor property ${owner.java.name}.$name"
            }
            require(current == null || previous == null || current.localId == previous.localId) {
                "Conflicting property identities for ${owner.java.name}.${property.name} and $name"
            }
            previous ?: current
        } ?: current
        val type = property.returnType
        val base = classRegistryBuilder.reflectedEdge(owner, type, stored?.type, stored?.declaredType)
        val ref = edge.resolve(classRegistryBuilder, owner, base, type).toTypeRef<T>()
        val declaration = classRegistryBuilder.declarationType(owner, type, propertyType = ref)
        return PropertyLayout(property, ref, declaration, stored?.localId ?: newLocalId, previousName ?: stored?.previousName)
    }
}

/** Creates a primitive or current class layout reference for [kClass] with the requested nullability. */
fun <T : Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { TypeRef(it, isNullable, TypeKind.Primitive) } ?: classLayoutBuilder(kClass).let {
        require(it.historicClassName == null) { "Current layout refers to read-only binding ${kClass.java.name}" }
        TypeRef(it.id, isNullable, it.typeKind)
    }
}
