/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import io.github.oshai.kotlinlogging.KotlinLogging
import net.codesup.hardgraph.core.codecs.BinaryValue
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.core.meta.persistent.StoredSchema
import net.codesup.hardgraph.core.meta.persistent.metaConfig
import net.codesup.hardgraph.core.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.core.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.core.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.core.codecs.impl.standardMapFactories
import net.codesup.hardgraph.core.codecs.impl.standardSequenceFactories
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URI
import java.sql.Timestamp
import java.time.*
import java.util.Date
import java.util.UUID
import kotlin.reflect.KClass

private val logger = KotlinLogging.logger("net.codesup.hardgraph.store")

/** Selects intrinsic IDs with weak reference identity as fallback and registers standard types before applying application overrides. */
fun ClassRegistryBuilder.defaultConfig(configure: ClassRegistryBuilder.() -> Unit): ClassRegistryBuilder {
    registerBootstrap { register -> register() }
    configure()
    return this
}

// Only standard value types contribute publication roots. Metamodel registrations follow outside that scope.
private inline fun <T> ClassRegistryBuilder.registerBootstrap(
    registerValueTypes: (ClassRegistryBuilder.() -> Unit) -> T,
): T {
    identityManagerFactory(IdentifiableIdentityManagerFactory())
    val defaults = registerValueTypes(ClassRegistryBuilder::registerDefaultValueTypes)
    metaConfig()
    return defaults
}

private fun ClassRegistryBuilder.registerDefaultValueTypes() {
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

    simpleValueClasses { registerStandardScalars() }
    valueClasses(BigDecimal::class, BigInteger::class) {
        if (storedVersion == null) finalInline()
    }
}

fun primitive(type: KClass<*>) = Content.Slot(StoredTypeRef(requireNotNull(PrimitiveCodecs.idFor(type)), false, TypeKind.Primitive))
fun group(vararg types: KClass<*>) = Content.Group(types.map(::primitive))

internal fun SimpleCodecRegistry.registerStandardScalars() {
    val secondsAndNanos = group(Long::class, Int::class)
    val zoneIdText = primitive(String::class)
    val integerBytes = Content.Repeat(primitive(Byte::class))
    codec<BigDecimal>(
        { value -> putByteArray(value.unscaledValue().toByteArray()).putInt(value.scale()) },
        { BigDecimal(BigInteger(getByteArray()), getInt()) },
        content = Content.Group(listOf(integerBytes, primitive(Int::class))),
    )
    codec<BigInteger>(
        { value -> putByteArray(value.toByteArray()) },
        { BigInteger(getByteArray()) },
        content = integerBytes,
    )
    codec<Duration>({ value ->
        putLong(value.seconds)
        putInt(value.nano)
    }, {
        Duration.ofSeconds(getLong(), getInt().toLong())
    }, content = secondsAndNanos)
    codec<LocalDate>({ value ->
        putInt(value.year)
        putByte(value.monthValue.toByte())
        putByte(value.dayOfMonth.toByte())
    }, { LocalDate.of(getInt(), getByte().toInt(), getByte().toInt()) }, content = group(Int::class, Byte::class, Byte::class))
    codec<Instant>({ instant ->
        putLong(instant.epochSecond)
        putInt(instant.nano)
    }, {
        val seconds = getLong()
        val nanos = getInt()
        Instant.ofEpochSecond(seconds, nanos.toLong())
    }, content = secondsAndNanos)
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
    codec<ZoneId>({ value -> putString(value.id) }, { ZoneId.of(getString()) }, content = zoneIdText)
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
        content = Content.Group(listOf(secondsAndNanos, zoneIdText))
        encoder {
            encode(it.toInstant()).encode(it.zone)
        }
        decoder {
            ZonedDateTime.ofInstant(decode<Instant>(), decode<ZoneId>())
        }
    }
    codec<Year>({ putInt(it.value) }, { Year.of(getInt()) }, content = primitive(Int::class))
    codec<YearMonth>(
        { putInt(it.year).putByte(it.monthValue.toByte()) },
        { YearMonth.of(getInt(), getByte().toInt()) }, content = group(Int::class, Byte::class))
    codec<MonthDay>(
        { putByte(it.monthValue.toByte()).putByte(it.dayOfMonth.toByte()) },
        { MonthDay.of(getByte().toInt(), getByte().toInt()) }, content = group(Byte::class, Byte::class))
    codec<Period>({ putInt(it.years).putInt(it.months).putInt(it.days) }, { Period.of(getInt(), getInt(), getInt()) },
        content = group(Int::class, Int::class, Int::class))
    codec<Date>({ putLong(it.time) }, { Date(getLong()) })
    codec<Timestamp>({ putLong(it.time).putInt(it.nanos) }, { Timestamp(getLong()).apply { nanos = getInt() } })
    codec<java.sql.Date>({ putLong(it.time) }, { java.sql.Date(getLong()) })

    val classLoader = Thread.currentThread().contextClassLoader ?: ClassRegistryBuilder::class.java.classLoader
    codec<KClass<*>>(
        { value -> putString(value.java.name) },
        {
            val name = getString()
            primitiveLiterals[name] ?: Class.forName(name, false, classLoader).kotlin
        },
        formatVersion = 2u,
    )
    codec<URI>({ putString(it.toString()) }, { URI(getString()) }, content = primitive(String::class))
    codec<BinaryValue>({ putByteArray(it.bytes()) }, { BinaryValue(getByteArray()) }, content = Content.Repeat(primitive(Byte::class)))
}

// Class.forName accepts binary names and array descriptors, but primitive names need a lookup.
private val primitiveLiterals = listOf(
    Boolean::class, Byte::class, Char::class, Short::class, Int::class,
    Long::class, Float::class, Double::class, Void.TYPE.kotlin,
).associateBy { it.java.name }

internal fun <T : Any> ClassRegistryBuilder.registerCollection(type: KClass<T>, fixedId: UUID? = null) {
    classLayoutBuilder(type, fixedId).apply {
        kind(TypeKind.ValueType)
        setCodecFactory(DefaultClassValueCodecFactory())
        setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(type))
    }
}

/** Opens a short-lived transaction to read committed metadata. */
fun ByteStore.readSchema(): StoredSchema = session().use { it.readSchema() }

/** Reads the schema visible in this transaction. */
fun ByteStoreSession.readSchema(): StoredSchema = RegistryMetadata(this).load()

/** Open using a schema snapshot from this store. Only configured classes derive write layouts. */
fun ByteStore.objectStore(schema: StoredSchema, block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    objectStore(schema, SchemaPublicationMode.Automatic, block)

/** Binds a schema snapshot with the selected write publication policy. */
fun ByteStore.objectStore(schema: StoredSchema, publicationMode: SchemaPublicationMode, block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    initializingStore { bindSchema(schema, false, publicationMode, block) }

/** Retains automatic write registration of available stored classes for existing callers. */
fun ByteStore.objectStore(block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    objectStore(SchemaPublicationMode.Automatic, block)

/** Opens the stored schema with the selected write publication policy. */
fun ByteStore.objectStore(publicationMode: SchemaPublicationMode, block: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    initializingStore { bindSchema(readSchema(), true, publicationMode, block) }

private inline fun <T> initializingStore(open: () -> T): T = try {
    open()
} catch (failure: Throwable) {
    logger.error(failure) { "Could not initialize object store" }
    throw failure
}

private fun ByteStore.bindSchema(
    schema: StoredSchema,
    discoverWriteClasses: Boolean,
    publicationMode: SchemaPublicationMode,
    configure: ClassRegistryBuilder.() -> Unit,
): ObjectStore {
    val builder = ClassRegistryBuilder(schema)
    val defaults = builder.registerBootstrap(builder::recordRegistrations)
    val model = defaults + builder.registerModel(configure)
    val registry = builder.build(discoverWriteClasses)
    return ObjectStore(this, registry, registry.createCodecs(), registry.classes.filter { it.kClass in model }, publicationMode)
}
