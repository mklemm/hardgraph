/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.*
import kotlin.test.*

/**
 * Checks substitution of nested generic parameters and rejection of invalid bindings without
 * opening a store.
 */
class CodecArgumentResolverTest {
    data class Box<T>(val item: T)

    @Test
    fun bindsNestedGenericSlotsWithoutAStoreSession() {
        val registry = ClassRegistry.build { referenceClass(Box::class) }
        val resolver = CodecArgumentResolver(registry, registry.createCodecs()) { false }
        val box = registry.layoutFor(Box::class).id
        val number = resolver.bind(TypeRef<Int>(requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive))
        val nullableSlot = TypeRef<Any>(TypeRefTarget.Parameter(0), true, null)
        val nested = TypeRef<Box<*>>(box, false, TypeKind.ReferenceType, listOf(nullableSlot))
        val outer = nested.copy(arguments = listOf(nested))
        val resolved = resolver.bindArgument(outer, listOf(number))

        val element = resolved.arguments.single().arguments.single()
        assertEquals(number.type.copy(isNullable = true), element.type)
        assertSame(number.codec, element.codec)
        assertEquals(element.type, resolved.type.arguments.single().arguments.single())
        assertFailsWith<IllegalArgumentException> { resolver.bindArgument(outer, emptyList()) }
        assertFailsWith<IllegalArgumentException> { resolver.bind(nested.copy(arguments = emptyList())) }
    }
}
