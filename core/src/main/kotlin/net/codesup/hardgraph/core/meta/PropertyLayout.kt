/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.core.meta.persistent.asInvariantDeclaration
import net.codesup.hardgraph.core.meta.persistent.toTypeRef
import net.codesup.hardgraph.core.meta.persistent.toStoredTypeRef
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
 * @property prop Reflected property on the bound JVM class. Its name may differ from the stored name.
 * @property typeLayout Wire binding for this property's slot.
 * @property declaredType Kotlin declaration tree, including use-site projections and collection classifiers.
 * @property visibility Visibility of the property declaration, or null if unavailable.
 * @property isVar True for a declared `var`, false for a `val`.
 * @property localId Stable property identity within the declaring class history.
 * @property previousName Predecessor name recorded by a rename hint, or null if none was supplied.
 * @property storedName Name of the property in the bound schema revision.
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
    /**
     * Builds a property layout from its reflected declaration and resolved wire [type].
     *
     * @param prop Reflected property on the bound JVM class. Its name may differ from the stored name.
     * @param type Resolved wire type used to encode or decode this property.
     * @param declaredType Kotlin declaration tree, including use-site projections and collection classifiers.
     * @param localId Stable property identity within the declaring class history.
     * @param previousName Predecessor name recorded by a rename hint, or null if none was supplied.
     */
    constructor(prop: KProperty1<P, T?>, type: TypeRef<T>, declaredType: TypeBound = type.toStoredTypeRef().asInvariantDeclaration(),
                localId: UUID = UUID.randomUUID(), previousName: String? = null) :
        this(prop, TypeRefLayout(type), declaredType, localId = localId, previousName = previousName)

    internal constructor(prop: KProperty1<P, T?>, stored: StoredPropertyLayout) :
        this(prop, TypeRefLayout(stored.type.toTypeRef()), stored.declaredType, stored.visibility, stored.isVar, stored.localId, stored.previousName, stored.name)

    /** Resolved wire type used to encode or decode this property. */
    val type: TypeRef<T> get() = typeLayout.type

    /**
     * Captures this property's stored name, stable identity, wire type and declaration metadata for schema
     * publication.
     */
    fun toStoreVersion() = StoredPropertyLayout(storedName, type.toStoredTypeRef(), declaredType, visibility, isVar, localId, previousName)
}
