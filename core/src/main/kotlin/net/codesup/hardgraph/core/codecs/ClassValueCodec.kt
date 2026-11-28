/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.ClassLayout
import kotlin.reflect.KClass

/** A value codec registered for a concrete class layout version. */
interface ClassValueCodec<T : Any> : ValueCodec<T> {
    /** Exact layout revision and runtime binding this codec handles. */
    val supportedClassLayout: ClassLayout<T>
    override val valueClass: KClass<T> get() = supportedClassLayout.kClass

    /** Supplies values to a builder already initialized by its owning decoder. */
    fun <Child : T> decodeInto(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>> = emptyList(),
    ) {
        error("Codec for ${valueClass.qualifiedName} does not decode into an existing builder")
    }
}
