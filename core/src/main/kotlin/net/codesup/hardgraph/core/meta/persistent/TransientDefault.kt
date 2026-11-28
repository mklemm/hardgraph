/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

/** Reconstruction policy for a declared property occupying no payload bytes. */
enum class TransientDefault {
    /** Let the bound JVM class initialize the property. */
    Declared,
    /** Supply null for a nullable declaration. */
    Null,
    /** Invoke the application's property-specific supplier on each reconstruction. */
    Supplied,
}
