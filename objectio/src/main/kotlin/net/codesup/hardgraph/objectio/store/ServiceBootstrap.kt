package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.impl.SingletonObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.impl.standardMapFactories
import net.codesup.hardgraph.objectio.codecs.impl.standardSequenceFactories
import net.codesup.hardgraph.objectio.meta.*
import java.math.BigDecimal
import java.math.BigInteger
import java.sql.Timestamp
import java.time.*
import java.util.Date
import java.util.UUID
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-23
 *
 */

internal fun ClassRegistryBuilder.metaConfig() {
    referenceClass<Any>(metadataLayoutId("any"))
    registerCollection(List::class, metadataLayoutId("list"))
    registerCollection(ArrayList::class, metadataLayoutId("array-list"))

    referenceClass<StoredClassLayout>(fixedClassRegistryMetaId) {
        identityManager(IdentifiableIdentityManager())
    }
    valueClass<PayloadEncoding>(metadataLayoutId("PayloadEncoding"))
    valueClass<PayloadEncoding.OrderedProperties>(metadataLayoutId("encoding-properties"))
    valueClass<PayloadEncoding.Sequence>(metadataLayoutId("encoding-sequence"))
    valueClass<PayloadEncoding.MapEntries>(metadataLayoutId("encoding-map"))
    valueClass<PayloadEncoding.EnumByName>(metadataLayoutId("encoding-enum"))
    valueClass<PayloadEncoding.Codec>(metadataLayoutId("encoding-codec"))
    valueClass<ProviderId>(metadataLayoutId("provider-id"))
    valueClass<TypeParameter>(metadataLayoutId("type-parameter"))
    valueClass<TypeBound>(metadataLayoutId("type-bound"))
    valueClass<kotlin.reflect.KVariance>(metadataLayoutId("variance"))
    valueClass<kotlin.reflect.KVisibility>(metadataLayoutId("property-visibility"))
    valueClass<ClassKind>(metadataLayoutId("class-kind"))
    valueClass<ClassModality>(metadataLayoutId("class-modality"))
    valueClass<InlineTypeTag>(metadataLayoutId("InlineTypeTag"))
    valueClass<StoredClassLayoutStructure>(metadataLayoutId("StoredClassLayoutStructure"))
    valueClass<StoredPropertyLayout>(metadataLayoutId("StoredPropertyLayout"))
    valueClass<StoredTypeRef>(metadataLayoutId("StoredTypeRef"))
    valueClass<TypeRefTarget>(metadataLayoutId("TypeRefTarget"))
    valueClass<TypeRefTarget.Layout>(fixedId = metadataLayoutId("type-ref-target-layout"))
    valueClass<TypeRefTarget.Parameter>(fixedId = metadataLayoutId("type-ref-target-parameter"))
    valueClass<TypeRefTarget.Star>(fixedId = metadataLayoutId("type-ref-target-star")) {
        setObjectBuilderFactory(SingletonObjectBuilderFactory(TypeRefTarget.Star))
    }
    valueClass<TypeKind>(metadataLayoutId("TypeKind")) {  }
}

private fun metadataLayoutId(name: String): UUID =
    UUID.nameUUIDFromBytes("hardgraph.registry-metadata.$name.v1".encodeToByteArray())

fun ClassRegistryBuilder.defaultConfig(configure: ClassRegistryBuilder.() -> Unit): ClassRegistryBuilder {

    val arrayClasses = listOf(
        CharArray::class,
        ByteArray::class,
        ShortArray::class,
        IntArray::class,
        LongArray::class,
        FloatArray::class,
        DoubleArray::class,
        BooleanArray::class,
        Array<Any>::class,
    )
    (arrayClasses + standardSequenceFactories.keys + standardMapFactories.keys).forEach { registerCollection(it) }

    metaConfig()

    simpleValueClasses { registerStandardScalars() }
    configure()
    return this
}

internal fun SimpleCodecRegistry.registerStandardScalars() {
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

private fun <T : Any> ClassRegistryBuilder.registerCollection(type: KClass<T>, fixedId: UUID? = null) {
    classLayoutBuilder(type, fixedId).apply {
        kind(TypeKind.ValueType)
        sequence(true)
        setCodecFactory(DefaultClassValueCodecFactory())
        setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(type))
    }
}

/** Reads committed metadata using only Hardgraph's bootstrap types. */
fun ByteStore.readSchema(): StoredSchema = RegistryMetadata(this).load()

/** Open using a schema snapshot from this store. Only configured classes derive write layouts. */
fun ByteStore.objectStore(schema: StoredSchema, block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    bindSchema(schema, false, block)

/** Retains automatic write registration of available stored classes for existing callers. */
fun ByteStore.objectStore(block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    bindSchema(readSchema(), true, block)

private fun ByteStore.bindSchema(
    schema: StoredSchema,
    discoverWriteClasses: Boolean,
    configure: ClassRegistryBuilder.() -> Unit,
): ObjectStore {
    val builder = ClassRegistryBuilder(schema).defaultConfig {}
    val model = builder.registerModel(configure)
    val registry = builder.build(discoverWriteClasses)
    return ObjectStore(this, registry, registry.createCodecs(), registry.classes.filter { it.kClass in model })
}
