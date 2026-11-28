/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.persistent.scalarFormat
import net.codesup.hardgraph.core.meta.ProviderId
import kotlin.reflect.KClass
import net.codesup.hardgraph.core.meta.ClassLayout

/**
 * Binds a simple codec to a layout after checking that their payload encodings agree.
 *
 * @property simpleCodec Scalar implementation to bind to compatible class layouts.
 */
class SimpleCodecAdapterFactory<T : Any>(val simpleCodec: SimpleCodecRegistry.SimpleCodec<T>) : CodecFactory<T> {
    override val acceptsUnboundStarProjections: Boolean get() = true
    override val includesBuilderProperties: Boolean get() = false
    override val providerId: ProviderId? get() = null
    override fun payloadEncoding(type: KClass<T>) = simpleCodec.encoding

    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> {
        val encoding = classLayout.payloadEncoding
        val compatible = encoding.scalarFormat?.let { it == simpleCodec.encoding.scalarFormat } ?: (encoding == simpleCodec.encoding)
        require(compatible) { "Layout ${classLayout.id} requires $encoding, configured ${simpleCodec.encoding}" }
        return SimpleCodecAdapter(simpleCodec, classLayout)
    }
}
