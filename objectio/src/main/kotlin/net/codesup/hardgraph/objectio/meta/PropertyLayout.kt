package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.toStoredTypeRef
import kotlin.reflect.KProperty1

/**
 * @author Mirko Klemm 2026-11-20
 *
 */

class PropertyLayout<P : Any, T : Any>(
    val prop: KProperty1<P, T?>,
    val typeLayout: TypeRefLayout<P, T>,
) {


    constructor(prop: KProperty1<P, T?>, type: TypeRef<T>) : this(prop, TypeRefLayout(type))

    val type: TypeRef<T> get() = typeLayout.type

    fun toStoreVersion() = StoredPropertyLayout(prop.name, type.toStoredTypeRef())
}
