/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import kotlin.reflect.KClass
import kotlin.reflect.full.cast

internal fun KClass<*>.declarationKind(): ClassKind = when {
    java.isAnnotation -> ClassKind.Annotation
    java.isInterface -> ClassKind.Interface
    java.isEnum -> ClassKind.Enum
    java.isRecord -> ClassKind.Record
    isValue -> ClassKind.ValueClass
    isCompanion -> ClassKind.CompanionObject
    java.isAnnotationPresent(Metadata::class.java) && singletonInstance() != null -> ClassKind.Object
    else -> ClassKind.Class
}

internal fun KClass<*>.declarationModality(): ClassModality = when {
    isSealed || (!java.isAnnotationPresent(Metadata::class.java) && java.isSealed) -> ClassModality.Sealed
    isFinal -> ClassModality.Final
    isAbstract -> ClassModality.Abstract
    else -> ClassModality.Open
}

internal fun KClass<*>.directSealedSubtypes(): List<KClass<*>> =
    if (java.isSealed) java.permittedSubclasses.map { it.kotlin } else sealedSubclasses

internal fun <T : Any> KClass<T>.singletonInstance(): T? = try {
    objectInstance
} catch (e: IllegalAccessException) {
    // Kotlin reflection identifies the object but may lack access to its JVM field.
    val field = if (isCompanion) {
        java.enclosingClass.getDeclaredField(checkNotNull(simpleName))
    } else {
        java.getDeclaredField("INSTANCE")
    }
    if (!field.trySetAccessible()) throw e
    cast(field.get(null))
}
