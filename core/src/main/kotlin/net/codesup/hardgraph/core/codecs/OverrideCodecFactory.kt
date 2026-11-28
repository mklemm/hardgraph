/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.persistent.scalarFormat
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.Decoder
import net.codesup.hardgraph.core.meta.Encoder
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import kotlin.reflect.KClass

/**
 * Combines a delegate factory with optional encoder and decoder overrides and checks the
 * selected format against the layout being bound.
 *
 * @property delegateCodecFactory Factory supplying the underlying class codec.
 * @property encoder Custom writer to install, or null to retain the delegate writer.
 * @property decoder Custom reader to install, or null to retain the delegate reader.
 * @property format Wire format required when either direction is overridden.
 */
class OverrideCodecFactory<T : Any>(
    val delegateCodecFactory: CodecFactory<T>,
    val encoder: Encoder<T>?,
    val decoder: Decoder<T>?,
    val format: PayloadEncoding.Codec?,
) : CodecFactory<T> {
    override val acceptsUnboundStarProjections: Boolean get() = delegateCodecFactory.acceptsUnboundStarProjections
    override val includesBuilderProperties: Boolean get() = delegateCodecFactory.includesBuilderProperties
    override val usesPropertyBuilder: Boolean get() = decoder == null && delegateCodecFactory.usesPropertyBuilder
    override val providerId: ProviderId? get() = null
    internal fun withDelegate(factory: CodecFactory<T>) =
        OverrideCodecFactory(factory, encoder, decoder, format)

    override fun useDeclaredType(declared: CodecArgument<T>, runtimeClass: KClass<*>, runtimeRegistered: Boolean): Boolean =
        delegateCodecFactory.useDeclaredType(declared, runtimeClass, runtimeRegistered)

    override fun payloadEncoding(type: KClass<T>): PayloadEncoding {
        if (encoder != null || decoder != null) {
            return requireNotNull(format) { "Declare codecFormat for the codec override on ${type.java.name}" }
        }
        return delegateCodecFactory.payloadEncoding(type)
    }

    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> {
        if (delegateCodecFactory is SimpleCodecAdapterFactory && classLayout.payloadEncoding is PayloadEncoding.EnumByName && classLayout.kClass.java.isEnum) {
            return SimpleCodecAdapter(SimpleCodecRegistry.enumCodec(classLayout.kClass, classLayout.payloadEncoding), classLayout)
        }
        if (encoder == null && decoder == null) {
            if (classLayout.payloadEncoding.scalarFormat != null) {
                val configured = delegateCodecFactory.payloadEncoding(classLayout.kClass)
                require(configured.scalarFormat == classLayout.payloadEncoding.scalarFormat) {
                    "Layout ${classLayout.id} requires ${classLayout.payloadEncoding}, configured $configured"
                }
            }
            return delegateCodecFactory.createCodec(codecRegistryBuilder, classLayout)
        }
        require(format == classLayout.payloadEncoding) { "Layout ${classLayout.id} requires ${classLayout.payloadEncoding}, configured $format" }
        val delegateLayout = classLayout.copyWith(encoding = delegateCodecFactory.payloadEncoding(classLayout.kClass))
        return OverrideCodec(delegateCodecFactory.createCodec(codecRegistryBuilder, delegateLayout), encoder, decoder, classLayout)
    }
}
