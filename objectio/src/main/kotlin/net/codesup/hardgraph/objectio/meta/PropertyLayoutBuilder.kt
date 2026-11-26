/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs.idFor
import net.codesup.hardgraph.objectio.meta.persistent.StoredPropertyLayout
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import net.codesup.hardgraph.objectio.meta.persistent.toTypeRef

/**
 * Configures a property’s storage kind and overrides for nested generic arguments, including
 * hard and soft object references.
 */
class PropertyLayoutBuilder<P : Any, T : Any> internal constructor(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val owner: KClass<P>,
    val property: KProperty1<P, T?>,
    private val stored: StoredPropertyLayout? = null,
) {
    private val edge = TypeRefLayoutBuilder()

    fun type(configure: TypeRefLayoutBuilder.() -> Unit) = edge.configure()

    var typeKind: TypeKind?
        get() = edge.typeKind
        set(value) { edge.typeKind = value }

    fun softReference() = edge.softReference()

    /** Shorthand for configuring a kind at a nested argument path. */
    fun kind(kind: TypeKind, vararg path: Int) = edge.kind(kind, *path)

    /** Overrides a nested argument. At least one zero-based type argument index is required. */
    fun argumentTypeKind(kind: TypeKind, vararg path: Int) {
        require(path.isNotEmpty()) { "Expected a nonempty type argument path" }
        kind(kind, *path)
    }

    fun build(): PropertyLayout<P, T> {
        val type = property.returnType
        val base = classRegistryBuilder.reflectedEdge(owner, type, stored?.type, stored?.declaredType)
        val ref = edge.resolve(classRegistryBuilder, owner, base, type).toTypeRef<T>()
        return PropertyLayout(property, ref, classRegistryBuilder.declarationType(owner, type, propertyType = ref))
    }
}

fun <T : Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { TypeRef(it, isNullable, TypeKind.Primitive) } ?: classLayoutBuilder(kClass).let {
        require(it.historicClassName == null) { "Current layout refers to read-only binding ${kClass.java.name}" }
        TypeRef(it.id, isNullable, it.typeKind)
    }
}
