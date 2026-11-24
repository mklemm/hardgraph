package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.*
import java.math.BigDecimal
import java.math.BigInteger
import java.sql.Timestamp
import java.time.*
import java.util.Date
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-23
 *
 */

internal fun ClassRegistryBuilder.metaConfig() {
    valueClass<StoredPropertyLayout>()
    valueClass<StoredClassLayout>()
    valueClass<ArrayList<StoredPropertyLayout>>()
    referenceClass<ClassLayoutVersion>(fixedClassRegistryMetaId) {
        identityManager(IdentifiableIdentityManager())
    }
}

fun ClassRegistryBuilder.defaultConfig(configure: ClassRegistryBuilder.() -> Unit): ClassRegistryBuilder {

    valueClasses(
        CharArray::class,
        ByteArray::class,
        ShortArray::class,
        IntArray::class,
        LongArray::class,
        FloatArray::class,
        DoubleArray::class,
        BooleanArray::class,
        Array<Any>::class,
        ArrayList::class,
        List::class,
        Collection::class,
        Iterable::class,
        MutableList::class,
        MutableSet::class,
        Set::class,
        LinkedHashSet::class,
    ) {
        sequence(true)
        setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(kClass))
    }

    metaConfig()

    simpleValueClasses {
        codec<BigDecimal>(
            { value -> putByteArray(value.unscaledValue().toByteArray()).putInt(value.scale()) },
            { BigDecimal(BigInteger(getByteArray()), getInt()) },
        )
        codec<BigInteger>(
            { value -> putByteArray(value.toByteArray()) },
            { BigInteger(getByteArray()) },
        )
        codec<Duration>({ value ->
            putLong(value.seconds)
            putInt(value.nano)
        }, {
            Duration.ofSeconds(getLong(), getInt().toLong())
        })
        codec<LocalDate>({ value ->
            putInt(value.year)
            putByte(value.monthValue.toByte())
            putByte(value.dayOfMonth.toByte())
        }, { LocalDate.of(getInt(), getByte().toInt(), getByte().toInt()) })
        codec<Instant>({ instant ->
            putLong(instant.epochSecond)
            putInt(instant.nano)
        }, {
            val seconds = getLong()
            val nanos = getInt()
            Instant.ofEpochSecond(seconds, nanos.toLong())
        })
        codec<LocalTime>({ value ->
            when {
                value.nano != 0 -> putByte(value.hour.toByte()).putByte(value.minute.toByte())
                    .putByte(value.second.toByte()).putInt(value.nano)

                value.second != 0 -> putByte(value.hour.toByte()).putByte(value.minute.toByte())
                    .putByte(value.second.inv().toByte())

                value.minute != 0 -> putByte(value.hour.toByte()).putByte(value.minute.inv().toByte())
                else -> putByte(value.hour.inv().toByte())
            }
        }, reader@{
            val hour = getByte().toInt()
            if (hour < 0) return@reader LocalTime.of(hour.inv(), 0)
            val minute = getByte().toInt()
            if (minute < 0) return@reader LocalTime.of(hour, minute.inv())
            val second = getByte().toInt()
            if (second < 0) return@reader LocalTime.of(hour, minute, second.inv())
            LocalTime.of(hour, minute, second, getInt())
        })
        codec<ZoneId>({ value -> putString(value.id) }, { ZoneId.of(getString()) })
        codec<ZoneOffset>({ value ->
            val seconds = value.totalSeconds
            if (seconds % 900 == 0) {
                putByte((seconds / 900).toByte())
            } else {
                putByte(127)
                putInt(seconds)
            }
        }, {
            val offset = getByte().toInt()
            ZoneOffset.ofTotalSeconds(if (offset == 127) getInt() else offset * 900)
        })
        codec<LocalDateTime> {
            encoder {
                encode(it.toLocalDate()).encode(it.toLocalTime())
            }
            decoder { LocalDateTime.of(decode<LocalDate>(), decode<LocalTime>()) }
        }
        codec<OffsetTime> {
            encoder {
                encode(it.toLocalTime()).encode(it.offset)
            }
            decoder {
                OffsetTime.of(decode<LocalTime>(), decode<ZoneOffset>())
            }
        }
        codec<OffsetDateTime> {
            encoder {
                encode(it.toLocalDate()).encode(it.toLocalTime()).encode(it.offset)
            }
            decoder {
                OffsetDateTime.of(decode<LocalDate>(), decode<LocalTime>(), decode<ZoneOffset>())
            }
        }
        codec<ZonedDateTime> {
            encoder {
                encode(it.toInstant()).encode(it.zone)
            }
            decoder {
                ZonedDateTime.ofInstant(decode<Instant>(), decode<ZoneId>())
            }
        }
        codec<Year>({ putInt(it.value) }, { Year.of(getInt()) })
        codec<YearMonth>(
            { putInt(it.year).putByte(it.monthValue.toByte()) },
            { YearMonth.of(getInt(), getByte().toInt()) })
        codec<MonthDay>(
            { putByte(it.monthValue.toByte()).putByte(it.dayOfMonth.toByte()) },
            { MonthDay.of(getByte().toInt(), getByte().toInt()) })
        codec<Period>({ putInt(it.years).putInt(it.months).putInt(it.days) }, { Period.of(getInt(), getInt(), getInt()) })
        codec<Date>({ putLong(it.time) }, { Date(getLong()) })
        codec<Timestamp>({ putLong(it.time).putInt(it.nanos) }, { Timestamp(getLong()).apply { nanos = getInt() } })
        codec<java.sql.Date>({ putLong(it.time) }, { java.sql.Date(getLong()) })

        codec<KClass<*>>(
            { value -> putString(value.qualifiedName!!) },
            { Class.forName(getString()).kotlin })
    }
    configure()
    return this
}

private fun createDefaultRegistry(metadata: StoredClassRegistry, configure: ClassRegistryBuilder.() -> Unit) =
    ClassRegistry.fromStored(metadata) {
        defaultConfig(configure)
    }


fun ByteStore.objectStore(block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore {
    val metadata = RegistryMetadata(this).load()
    val layoutRegistry = createDefaultRegistry(metadata, block)
    val codecRegistry = layoutRegistry.createCodecs()
    val runtimeCodecRegistryBuilder = CodecRegistryBuilder(layoutRegistry, codecRegistry)
    return ObjectStore(this, layoutRegistry, MetadataTracker(metadata), runtimeCodecRegistryBuilder)
}

