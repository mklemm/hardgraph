/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

/**
 * Selects how a value is represented in a containing payload: primitive bytes, an inline value,
 * an exact object revision, or an object history ID.
 */
enum class TypeKind {
    Primitive,
    ValueType,
    /** Hard reference to an exact object version. */
    ReferenceType,
    /** Reference to the latest visible version of an object history. */
    SoftReferenceType
}

internal fun TypeKind?.isReferenceKind(): Boolean =
    this == TypeKind.ReferenceType || this == TypeKind.SoftReferenceType
