/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import kotlin.reflect.KVariance

/**
 * A declared type in a property, bound or supertype, including the projection at its use site. A star has no projection variance.
 *
 * @property target Class, enclosing parameter or star referenced by this declaration node.
 * @property isNullable Whether the declared type at this node permits null.
 * @property variance Use-site projection at this node, or null for a star.
 * @property arguments Nested declared arguments in source order, retaining their own projections.
 * @property kotlinCollectionClassifier Kotlin collection classifier when known, distinguishing read-only and mutable uses after JVM erasure.
 */
data class TypeBound(
    val target: TypeRefTarget,
    val isNullable: Boolean,
    val variance: KVariance?,
    val arguments: List<TypeBound>,
    val kotlinCollectionClassifier: String? = null,
)
