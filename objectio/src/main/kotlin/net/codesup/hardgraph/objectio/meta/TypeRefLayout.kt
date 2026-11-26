/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import kotlin.reflect.KClass

/**
 * Binds a field or element type to the enclosing codec’s generic arguments when a value is read
 * or written.
 */
class TypeRefLayout<P : Any, T : Any>(val type: TypeRef<T>) {
    internal fun bind(context: CodecContext, arguments: List<CodecArgument<*>>, expectedClass: KClass<*>): CodecArgument<T> =
        context.bindArgument(type, arguments, expectedClass)
}
