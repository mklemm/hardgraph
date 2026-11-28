/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.persistent.scalarFormat
import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import kotlin.reflect.KClass

/**
 * Registers scalar readers and writers by class and format, allowing a reader to select an older
 * format independently of the current writer.
 */
class SimpleCodecRegistry() {
    /** Current scalar codec for each registered runtime class. */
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
        /** Creates a scalar codec registry and installs the registrations in [block]. */
        fun build(block: SimpleCodecRegistry.() -> Unit): SimpleCodecRegistry =
            SimpleCodecRegistry().apply(block)

        /**
         * Creates a codec that stores enum constant names. When supplied, [stored] determines which symbols
         * the wire format accepts.
         */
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

    /**
     * @property type Runtime class served by this scalar format.
     * @property encoding Persisted description used to identify or inspect the payload.
     * @property put Writes one scalar payload to the receiving sink.
     * @property get Reads one scalar payload from the receiving source.
     */
    data class SimpleCodec<T : Any>(val type: KClass<T>, val encoding: PayloadEncoding, val put: SimpleEncoder<T>, val get: SimpleDecoder<T>)

    /**
     * @property type Runtime class for which the scalar codec is being configured.
     * @property format Format name and version used to identify this codec on reopen.
     */
    inner class SimpleCodecBuilder<T : Any>(val type: KClass<T>, val format: PayloadEncoding.Codec) {
        private lateinit var putFunc: SimpleEncoder<T>
        private lateinit var getFunc: SimpleDecoder<T>
        /** Optional wire description for inspection. Typed reads and writes use the registered functions. */
        var content: Content<StoredTypeRef>? = null

        /** Supplies the function that writes one scalar payload of this format. */
        fun encoder(encoder: SimpleEncoder<T>) {
            putFunc = encoder
        }

        /** Supplies the function that reads one scalar payload of this format. */
        fun decoder(decoder: SimpleDecoder<T>) {
            getFunc = decoder
        }

        /** Writes [v] using the scalar codec already registered for [V] and returns this sink. */
        inline fun <reified V : Any> DataSink.encode(v: V): DataSink =
            baseCodec<V>().run {
                put(v)
                this@encode
            }


        /** Reads one nested scalar using the codec already registered for [V]. */
        inline fun <reified V : Any> DataSource.decode(): V =
            baseCodec<V>().run {
                get()
            }


        /** Builds a scalar codec from the configured encoder, decoder and optional content descriptor. */
        fun build(): SimpleCodec<T> = SimpleCodec(type, content?.let { PayloadEncoding.DescribedCodec(format, it) } ?: format, putFunc, getFunc)
    }

    /**
     * Registers [writer] and [reader] as the current scalar codec for [T]. The format ID and version
     * identify its wire format on reopen.
     */
    inline fun <reified T : Any> codec(noinline writer: SimpleEncoder<T>, noinline reader: SimpleDecoder<T>, formatId: String = T::class.java.name, formatVersion: UInt = 1u,
        content: Content<StoredTypeRef>? = null): SimpleCodec<T> {
        val format = PayloadEncoding.Codec(formatId, formatVersion)
        return register(SimpleCodec(T::class, content?.let { PayloadEncoding.DescribedCodec(format, it) } ?: format, writer, reader))
    }

    /** Registers a scalar codec for [T] configured by [block]. Supply both an encoder and a decoder for this format. */
    inline fun <reified T : Any> codec(formatId: String = T::class.java.name, formatVersion: UInt = 1u, noinline block: SimpleCodecBuilder<T>.() -> Unit) =
        register(SimpleCodecBuilder(T::class, PayloadEncoding.Codec(formatId, formatVersion)).apply(block).build())


    /** Returns the current scalar codec for [T], which must already be registered. */
    inline fun <reified T : Any> baseCodec(): SimpleCodec<T> = codecs[T::class] as SimpleCodec<T>
}
