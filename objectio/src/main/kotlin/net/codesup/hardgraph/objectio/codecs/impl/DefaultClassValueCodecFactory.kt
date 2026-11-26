/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.parameterSlot
import kotlin.reflect.KClass

/**
 * Selects the built-in property, sequence, or map codec according to the layout’s payload
 * encoding.
 */
class DefaultClassValueCodecFactory<T : Any> : CodecFactory<T> {
    override val providerId: ProviderId? get() = null
    override fun payloadEncoding(type: KClass<T>, sequence: Boolean): PayloadEncoding = when {
        !sequence -> PayloadEncoding.OrderedProperties
        Map::class.java.isAssignableFrom(type.java) -> PayloadEncoding.MapEntries(parameterSlot(0), parameterSlot(1))
        else -> PayloadEncoding.Sequence(parameterSlot(0))
    }

    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> =
        when (classLayout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> DefaultClassValueCodec(classLayout, codecRegistryBuilder.classRegistry)
            is PayloadEncoding.MapEntries -> MapClassValueCodec(classLayout)
            is PayloadEncoding.Sequence -> SequenceClassValueCodec(classLayout)
            else -> error("Layout ${classLayout.id} requires ${classLayout.payloadEncoding}")
        }
}
