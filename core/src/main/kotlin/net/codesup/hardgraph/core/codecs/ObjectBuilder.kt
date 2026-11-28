/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.PropertyLayout
import net.codesup.hardgraph.core.meta.persistent.TransientDefault

/**
 * Receives decoded fields or container contents and constructs the object once those values are
 * available.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilder<P:Any> {
    /** Called once by the owning decoder before any values or build(), including for empty payloads. */
    fun beginObject(input: BuilderInput) {}

    /**
     * The instance a back-reference may use after [beginObject] and before [build].
     * Builders that opt in must populate this instance in place and return it from [build].
     * Constructor-based builders use the default and require completed constructor arguments.
     */
    val instanceUnderConstruction: P? get() = null

    /** Receives one value after beginObject and before build. */
    fun accept(value: BuilderValue<P>)

    /** Receives an omitted field at its declaration position. Builders can leave declared defaults to construction. */
    fun acceptTransient(property: PropertyLayout<in P, *>) {
        require(property.transientDefault == TransientDefault.Declared) {
            "This builder must implement acceptTransient to populate ${property.prop}"
        }
    }

    /** Returns the decoded instance. The record reader assigns its stored ID after decoding. */
    fun build():P
}
