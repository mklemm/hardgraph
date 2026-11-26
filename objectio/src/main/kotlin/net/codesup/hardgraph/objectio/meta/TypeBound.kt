/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import kotlin.reflect.KVariance

/** A declared type in a property, bound or supertype, including the projection at its use site. A star has no projection variance. */
data class TypeBound(
    val target: TypeRefTarget,
    val isNullable: Boolean,
    val variance: KVariance?,
    val arguments: List<TypeBound>,
    val kotlinCollectionClassifier: String? = null,
)
