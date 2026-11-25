package net.codesup.hardgraph.objectio.meta

import kotlin.reflect.KClass
import kotlin.reflect.full.cast

enum class ClassKind {
    Class, Interface, Enum, Annotation, Object, CompanionObject, ValueClass, Record;

    val isInterface: Boolean get() = this == Interface || this == Annotation
}

enum class ClassModality { Final, Open, Abstract, Sealed }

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
