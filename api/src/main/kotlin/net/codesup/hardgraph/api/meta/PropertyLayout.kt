/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.meta

import net.codesup.hardgraph.api.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.api.meta.persistent.asInvariantDeclaration
import net.codesup.hardgraph.api.meta.persistent.toTypeRef
import net.codesup.hardgraph.api.meta.persistent.toStoredTypeRef
import java.util.UUID
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KVisibility
import kotlin.reflect.KProperty1

/**
 * Binds a JVM property accessor to its codec type and preserves the property declaration
 * recorded in the schema.
 *
 * @author Mirko Klemm 2026-11-20
 *
 */

class PropertyLayout<P : Any, T : Any>(
    val prop: KProperty1<P, T?>,
    val typeLayout: TypeRefLayout<P, T>,
    val declaredType: TypeBound = typeLayout.type.toStoredTypeRef().asInvariantDeclaration(),
    val visibility: KVisibility? = prop.visibility,
    val isVar: Boolean = prop is KMutableProperty1<*, *>,
    val localId: UUID = UUID.randomUUID(),
    val previousName: String? = null,
    val storedName: String = prop.name,
) {
    /** Builds a property layout from its reflected declaration and resolved wire [type]. */
    constructor(prop: KProperty1<P, T?>, type: TypeRef<T>, declaredType: TypeBound = type.toStoredTypeRef().asInvariantDeclaration(),
                localId: UUID = UUID.randomUUID(), previousName: String? = null) :
        this(prop, TypeRefLayout(type), declaredType, localId = localId, previousName = previousName)

    internal constructor(prop: KProperty1<P, T?>, stored: StoredPropertyLayout) :
        this(prop, TypeRefLayout(stored.type.toTypeRef()), stored.declaredType, stored.visibility, stored.isVar, stored.localId, stored.previousName, stored.name)

    val type: TypeRef<T> get() = typeLayout.type

    /**
     * Captures this property's stored name, stable identity, wire type and declaration metadata for schema
     * publication.
     */
    fun toStoreVersion() = StoredPropertyLayout(storedName, type.toStoredTypeRef(), declaredType, visibility, isVar, localId, previousName)
}
