/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.persistent.asInvariantDeclaration
import net.codesup.hardgraph.objectio.meta.persistent.toTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.toStoredTypeRef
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
) {


    constructor(prop: KProperty1<P, T?>, type: TypeRef<T>, declaredType: TypeBound = type.toStoredTypeRef().asInvariantDeclaration()) :
        this(prop, TypeRefLayout(type), declaredType)

    internal constructor(prop: KProperty1<P, T?>, stored: StoredPropertyLayout) :
        this(prop, TypeRefLayout(stored.type.toTypeRef()), stored.declaredType, stored.visibility, stored.isVar)

    val type: TypeRef<T> get() = typeLayout.type

    fun toStoreVersion() = StoredPropertyLayout(prop.name, type.toStoredTypeRef(), declaredType, visibility, isVar)
}
