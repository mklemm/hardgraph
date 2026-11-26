/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import kotlin.reflect.KClass

/**
 * Builds a codec for a specific class layout and describes the payload encoding that the layout
 * publishes.
 */
interface CodecFactory<T : Any> : LayoutComponent {
    /** Whether non-container layouts include persistent properties selected by the object builder factory. */
    val includesBuilderProperties: Boolean get() = true

    /** Whether the decoder uses the object builder for ordered-property payloads. */
    val usesPropertyBuilder: Boolean get() = false

    /**
     * Selects the declared binding when writing a polymorphic reference or inline value.
     * Called for a differing runtime class, before resolving its layout. Returning true keeps
     * the declared type arguments and requires this codec to handle the supplied subtype.
     * By default the runtime class must be registered and its type arguments are inferred.
     * Reads follow the layout recorded by the writer.
     */
    fun useDeclaredType(declared: CodecArgument<T>, runtimeClass: KClass<*>, runtimeRegistered: Boolean): Boolean = false

    fun payloadEncoding(type: KClass<T>): PayloadEncoding

    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T>
}
