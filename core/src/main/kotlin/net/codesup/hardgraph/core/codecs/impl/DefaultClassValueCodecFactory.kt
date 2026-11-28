/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.codecs.ClassValueCodec
import net.codesup.hardgraph.core.codecs.CodecFactory
import net.codesup.hardgraph.core.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.parameterSlot
import net.codesup.hardgraph.core.codecs.CodecArgument
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

/**
 * Selects the built-in property, sequence, or map codec according to the layout’s payload
 * encoding. Supply [encoding] to override the default inferred from the Kotlin class.
 *
 * @param encoding Explicit payload descriptor, or null to infer one from the target class.
 */
class DefaultClassValueCodecFactory<T : Any>(private val encoding: PayloadEncoding? = null) : CodecFactory<T> {
    override val usesPropertyBuilder: Boolean get() = true
    override val providerId: ProviderId? get() = null
    override fun useDeclaredType(declared: CodecArgument<T>, runtimeClass: KClass<*>, runtimeRegistered: Boolean): Boolean {
        val type = declared.codec.valueClass
        if (type == EnumSet::class) return true
        // Standard factories can reconstruct unknown implementations. A Set declaration also
        // lacks the backing value type needed to reconstruct a KeySetView.
        return (type in standardSequenceFactories || type in standardMapFactories) &&
            (!runtimeRegistered || runtimeClass == ConcurrentHashMap.KeySetView::class)
    }

    override fun payloadEncoding(type: KClass<T>): PayloadEncoding = encoding ?: when {
        type in standardMapFactories -> PayloadEncoding.Content(
            Content.Repeat(Content.Group(listOf(Content.Slot(parameterSlot(0)), Content.Slot(parameterSlot(1)))))
        )
        type.java.isArray || type in standardSequenceFactories ||
            (!type.java.isEnum && Iterable::class.java.isAssignableFrom(type.java)) ->
            PayloadEncoding.Content(Content.Repeat(Content.Slot(parameterSlot(0))))
        else -> PayloadEncoding.OrderedProperties
    }

    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> =
        when (classLayout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> DefaultClassValueCodec(classLayout, codecRegistryBuilder.classRegistry)
            is PayloadEncoding.Content -> if (Map::class.java.isAssignableFrom(classLayout.kClass.java)) {
                MapClassValueCodec(classLayout)
            } else SequenceClassValueCodec(classLayout)
            else -> error("Layout ${classLayout.id} requires ${classLayout.payloadEncoding}")
        }
}
