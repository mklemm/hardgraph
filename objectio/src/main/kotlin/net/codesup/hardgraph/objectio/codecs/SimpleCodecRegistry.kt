package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import kotlin.reflect.KClass

class SimpleCodecRegistry() {
    val codecs: MutableMap<KClass<*>, SimpleCodec<*>> = mutableMapOf()

    companion object {
        fun build(block: SimpleCodecRegistry.() -> Unit): SimpleCodecRegistry =
            SimpleCodecRegistry().apply(block)

    }


    typealias SimpleEncoder<V> = DataSink.(v: V) -> Unit
    typealias SimpleDecoder<V> = DataSource.() -> V

    data class SimpleCodec<T : Any>(val type: KClass<T>, val put: SimpleEncoder<T>, val get: SimpleDecoder<T>, val allowSubclasses: Boolean)

    inner class SimpleCodecBuilder<T : Any>(val type: KClass<T>) {
        private lateinit var putFunc: SimpleEncoder<T>
        private lateinit var getFunc: SimpleDecoder<T>
        private var allowSubclasses: Boolean = false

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


        fun build(): SimpleCodec<T> = SimpleCodec(type, putFunc, getFunc, allowSubclasses)
    }

    inline fun <reified T : Any> codec(allowSubclasses: Boolean, noinline writer: SimpleEncoder<T>, noinline reader: SimpleDecoder<T>) =
        SimpleCodec(T::class, writer, reader, allowSubclasses).also { codecs[T::class] = it }

    inline fun <reified T : Any> codec(noinline writer: SimpleEncoder<T>, noinline reader: SimpleDecoder<T>) =
        SimpleCodec(T::class, writer, reader, false).also { codecs[T::class] = it }

    inline fun <reified T : Any> codec(noinline block: SimpleCodecBuilder<T>.() -> Unit) =
        SimpleCodecBuilder(T::class).apply(block).build().also { codecs[T::class] = it }



    inline fun <reified T : Any> baseCodec(): SimpleCodec<T> = codecs[T::class] as SimpleCodec<T>
}
