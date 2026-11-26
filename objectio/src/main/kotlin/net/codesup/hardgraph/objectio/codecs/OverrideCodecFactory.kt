/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import kotlin.reflect.KClass

/**
 * Combines a delegate factory with optional encoder and decoder overrides and checks the
 * selected format against the layout being bound.
 */
class OverrideCodecFactory<T : Any>(
    val delegateCodecFactory: CodecFactory<T>,
    val encoder: Encoder<T>?,
    val decoder: Decoder<T>?,
    val format: PayloadEncoding.Codec?,
    private val sequence: Boolean,
) : CodecFactory<T> {
    override val providerId: ProviderId? get() = null
    internal fun withDelegate(factory: CodecFactory<T>, sequence: Boolean) =
        OverrideCodecFactory(factory, encoder, decoder, format, sequence)

    override fun payloadEncoding(type: KClass<T>, sequence: Boolean): PayloadEncoding {
        if (encoder != null || decoder != null) {
            return requireNotNull(format) { "Declare codecFormat for the codec override on ${type.java.name}" }
        }
        return delegateCodecFactory.payloadEncoding(type, sequence)
    }

    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> {
        if (delegateCodecFactory is SimpleCodecAdapterFactory && classLayout.payloadEncoding is PayloadEncoding.EnumByName && classLayout.kClass.java.isEnum) {
            return SimpleCodecAdapter(SimpleCodecRegistry.enumCodec(classLayout.kClass, classLayout.payloadEncoding), classLayout)
        }
        if (encoder == null && decoder == null) {
            if (classLayout.payloadEncoding is PayloadEncoding.Codec) {
                val configured = delegateCodecFactory.payloadEncoding(classLayout.kClass, sequence)
                require(configured == classLayout.payloadEncoding) {
                    "Layout ${classLayout.id} requires ${classLayout.payloadEncoding}, configured $configured"
                }
            }
            return delegateCodecFactory.createCodec(codecRegistryBuilder, classLayout)
        }
        require(format == classLayout.payloadEncoding) { "Layout ${classLayout.id} requires ${classLayout.payloadEncoding}, configured $format" }
        val delegateLayout = classLayout.copyWith(encoding = delegateCodecFactory.payloadEncoding(classLayout.kClass, sequence))
        return OverrideCodec(delegateCodecFactory.createCodec(codecRegistryBuilder, delegateLayout), encoder, decoder, classLayout)
    }
}
