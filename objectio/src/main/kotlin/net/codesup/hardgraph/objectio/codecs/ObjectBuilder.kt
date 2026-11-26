/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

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

    /** Receives one value after beginObject and before build. */
    fun accept(value: BuilderValue<P>)

    /** Returns the decoded instance. The record reader assigns its stored ID after decoding. */
    fun build():P
}
