/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.Content
import net.codesup.hardgraph.objectio.meta.persistent.scalarFormat
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import kotlin.reflect.KClass

/**
 * Registers scalar readers and writers by class and format, allowing a reader to select an older
 * format independently of the current writer.
 */
class SimpleCodecRegistry() {
    val codecs: MutableMap<KClass<*>, SimpleCodec<*>> = mutableMapOf()

    internal val formats = mutableMapOf<PayloadEncoding.Codec, SimpleCodec<*>>()

    @PublishedApi
    internal fun <T : Any> register(codec: SimpleCodec<T>): SimpleCodec<T> {
        val key = requireNotNull(codec.encoding.scalarFormat)
        require(formats.putIfAbsent(key, codec) == null) { "Duplicate codec provider $key" }
        codecs[codec.type] = codec
        return codec
    }

    companion object {
        fun build(block: SimpleCodecRegistry.() -> Unit): SimpleCodecRegistry =
            SimpleCodecRegistry().apply(block)

        fun <T : Any> enumCodec(type: KClass<T>, stored: PayloadEncoding.EnumByName? = null): SimpleCodec<T> {
            val constants = requireNotNull(type.java.enumConstants) { "${type.qualifiedName} is not an enum class" }
            val constantsByName = constants.associateBy { (it as Enum<*>).name }
            val encoding = stored ?: PayloadEncoding.EnumByName(constantsByName.keys.sorted())
            val allowed = encoding.symbols.toSet()
            return SimpleCodec(type, encoding, {
                val name = (it as Enum<*>).name
                require(name in allowed) { "Unknown stored enum symbol '$name'" }
                putString(name)
            }) {
                val name = getString()
                require(name in allowed) { "Unknown stored enum symbol '$name'" }
                requireNotNull(constantsByName[name]) { "Unknown enum constant '$name' for ${type.qualifiedName}" }
            }
        }
    }


    typealias SimpleEncoder<V> = DataSink.(v: V) -> Unit
    typealias SimpleDecoder<V> = DataSource.() -> V

    data class SimpleCodec<T : Any>(val type: KClass<T>, val encoding: PayloadEncoding, val put: SimpleEncoder<T>, val get: SimpleDecoder<T>)

    inner class SimpleCodecBuilder<T : Any>(val type: KClass<T>, val format: PayloadEncoding.Codec) {
        private lateinit var putFunc: SimpleEncoder<T>
        private lateinit var getFunc: SimpleDecoder<T>
        /** Optional wire description for inspection. Typed reads and writes use the registered functions. */
        var content: Content<StoredTypeRef>? = null

        fun encoder(encoder: SimpleEncoder<T>) {
            putFunc = encoder
        }

        fun decoder(decoder: SimpleDecoder<T>) {
            getFunc = decoder
        }

        inline fun <reified V : Any> DataSink.encode(v: V): DataSink =
            baseCodec<V>().run {
                put(v)
                this@encode
            }


        inline fun <reified V : Any> DataSource.decode(): V =
            baseCodec<V>().run {
                get()
            }


        fun build(): SimpleCodec<T> = SimpleCodec(type, content?.let { PayloadEncoding.DescribedCodec(format, it) } ?: format, putFunc, getFunc)
    }

    inline fun <reified T : Any> codec(noinline writer: SimpleEncoder<T>, noinline reader: SimpleDecoder<T>, formatId: String = T::class.java.name, formatVersion: UInt = 1u,
        content: Content<StoredTypeRef>? = null): SimpleCodec<T> {
        val format = PayloadEncoding.Codec(formatId, formatVersion)
        return register(SimpleCodec(T::class, content?.let { PayloadEncoding.DescribedCodec(format, it) } ?: format, writer, reader))
    }

    inline fun <reified T : Any> codec(formatId: String = T::class.java.name, formatVersion: UInt = 1u, noinline block: SimpleCodecBuilder<T>.() -> Unit) =
        register(SimpleCodecBuilder(T::class, PayloadEncoding.Codec(formatId, formatVersion)).apply(block).build())


    inline fun <reified T : Any> baseCodec(): SimpleCodec<T> = codecs[T::class] as SimpleCodec<T>
}
