/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.persistent.scalarFormat
import net.codesup.hardgraph.objectio.meta.ProviderId
import kotlin.reflect.KClass
import net.codesup.hardgraph.objectio.meta.ClassLayout

/** Binds a simple codec to a layout after checking that their payload encodings agree. */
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
