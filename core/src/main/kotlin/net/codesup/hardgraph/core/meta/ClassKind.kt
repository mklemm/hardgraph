/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

/**
 * Identifies the declaration behind a stored layout, including interfaces, Kotlin objects, enum
 * classes, and records.
 */
enum class ClassKind {
    Class, Interface, Enum, Annotation, Object, CompanionObject, ValueClass, Record;

    /** Whether the declaration is an interface or an annotation class. */
    val isInterface: Boolean get() = this == Interface || this == Annotation
}
