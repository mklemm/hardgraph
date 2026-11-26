/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

/**
 * Identifies the declaration behind a stored layout, including interfaces, Kotlin objects, enum
 * classes, and records.
 */
enum class ClassKind {
    Class, Interface, Enum, Annotation, Object, CompanionObject, ValueClass, Record;

    val isInterface: Boolean get() = this == Interface || this == Annotation
}
