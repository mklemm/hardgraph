/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.codecs.CodecArgument
import kotlin.reflect.KClass

/**
 * Binds a field or element type to the enclosing codec’s generic arguments when a value is read
 * or written.
 *
 * @property type Wire type of the slot, including nullability, storage kind and nested arguments.
 */
class TypeRefLayout<P : Any, T : Any>(val type: TypeRef<T>) {
    internal fun bind(context: CodecContext, arguments: List<CodecArgument<*>>, expectedClass: KClass<*>): CodecArgument<T> =
        context.bindArgument(type, arguments, expectedClass)
}
