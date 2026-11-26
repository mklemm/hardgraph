/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.TypeKind
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import java.sql.Timestamp
import java.time.*
import java.util.*
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies round trips for registered scalar formats, collections, and automatically discovered
 * enums.
 */
class DefaultCustomTypesTest {
    @Test
    fun roundsTripAutomaticallyDiscoveredEnums() {
        testClasses { referenceClass<EnumValues>() }.use { (session, registry) ->
            val layout = registry.layoutFor(Mode::class)
            assertEquals(TypeKind.ValueType, layout.kind)
            assertTrue(layout.propertyLayouts.isEmpty())

            for (mode in listOf(Mode.Custom, null)) {
                val input = EnumValues(mode, arrayListOf(Mode.Plain, Mode.Custom))
                assertEquals(input, session.get(session.put(input), EnumValues::class))
            }

            val id = session.put(Mode.Custom)
            val stored = session.storeSession.load(id)
            assertEquals(layout.id, stored.type.typeId)
            assertEquals("Custom", ByteBufferDataSource(ByteBuffer.wrap(stored.bytes)).getString())
            assertSame(Mode.Custom, session.get(id, Mode::class))
            session.delete(Mode.Custom)
            assertNull(session.find(id, Mode::class))
        }
    }

    enum class Mode {
        Plain,
        Custom {
            override fun toString() = "custom display name"
        },
    }

    data class EnumValues(val selected: Mode?, val modes: ArrayList<Mode>)

    @Test
    fun roundsTripScalarCustomTypes() {
        val (_, registry, codecs, context) = testClasses()

        fun <T : Any> check(type: KClass<T>, vararg values: T) {
            val codec = codecs.find(registry.layoutFor(type))!!
            for (value in values) {
                assertEquals(value, context.load(context.store(value, codec), codec), type.qualifiedName)
            }
        }

        check(Duration::class, Duration.ZERO, Duration.ofSeconds(-2, 123))
        check(LocalDate::class, LocalDate.of(2024, 2, 29), LocalDate.of(-44, 3, 15))
        check(Instant::class, Instant.ofEpochSecond(-1, 123_456_789))
        check(LocalTime::class, LocalTime.MIDNIGHT, LocalTime.of(23, 0), LocalTime.of(12, 34),
            LocalTime.of(12, 34, 56), LocalTime.of(12, 34, 56, 123))
        check(ZoneId::class, ZoneId.of("Europe/Berlin"), ZoneOffset.UTC)
        check(ZoneOffset::class, ZoneOffset.ofHoursMinutes(-5, -30), ZoneOffset.ofTotalSeconds(1234))
        check(LocalDateTime::class, LocalDateTime.of(2024, 2, 29, 12, 34))
        check(OffsetTime::class, OffsetTime.of(12, 0, 0, 0, ZoneOffset.ofHours(2)))
        check(OffsetDateTime::class, OffsetDateTime.parse("2024-02-29T12:34:56.123456789+05:30"))
        val overlap = ZonedDateTime.of(2024, 10, 27, 2, 30, 0, 0, ZoneId.of("Europe/Berlin"))
        check(ZonedDateTime::class, overlap, overlap.withLaterOffsetAtOverlap())
        check(Year::class, Year.of(-44))
        check(YearMonth::class, YearMonth.of(2024, 2))
        check(MonthDay::class, MonthDay.of(2, 29))
        check(Period::class, Period.of(-1, 2, 30))
        check(Date::class, Date(-1_234_567))
        check(Timestamp::class, Timestamp.from(Instant.ofEpochSecond(-1, 123_456_789)))
        check(java.sql.Date::class, java.sql.Date(-86_400_000))
        check(BigInteger::class, BigInteger.ZERO, BigInteger("-123456789012345678901234567890"))
        check(BigDecimal::class, BigDecimal("-12345678901234567890.00100"), BigDecimal("1E+20"))
    }

    @Test
    fun roundsTripRegisteredSequenceTypes() {
        val (_, registry, codecs, context) = testClasses {
            referenceClass(Sequences::class) {}
        }
        val codec = checkNotNull(codecs.find(registry.layoutFor(Sequences::class)))
        val input = Sequences(
            charArrayOf('é', '\u0000'), byteArrayOf(Byte.MIN_VALUE, Byte.MAX_VALUE),
            shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE), intArrayOf(Int.MIN_VALUE, Int.MAX_VALUE),
            longArrayOf(Long.MIN_VALUE, Long.MAX_VALUE), floatArrayOf(-0.0f, Float.POSITIVE_INFINITY),
            doubleArrayOf(-0.0, Double.NEGATIVE_INFINITY), booleanArrayOf(true, false),
            arrayOf("é", null), arrayListOf(1, 2), arrayListOf(3), arrayListOf(4), arrayListOf(5),
            arrayListOf(6), linkedSetOf(7, 8), linkedSetOf(9),
        )
        val result = context.load(context.store(input, codec), codec)
        assertContentEquals(input.chars, result.chars)
        assertContentEquals(input.bytes, result.bytes)
        assertContentEquals(input.shorts, result.shorts)
        assertContentEquals(input.ints, result.ints)
        assertContentEquals(input.longs, result.longs)
        assertContentEquals(input.floats, result.floats)
        assertContentEquals(input.doubles, result.doubles)
        assertContentEquals(input.booleans, result.booleans)
        assertContentEquals(input.array, result.array)
        assertEquals(input.arrayList, result.arrayList)
        assertEquals(input.list, result.list)
        assertEquals(input.mutableList, result.mutableList)
        assertEquals(input.collection.toList(), result.collection.toList())
        assertEquals(input.iterable.toList(), result.iterable.toList())
        assertEquals(input.set, result.set)
        assertEquals(input.mutableSet, result.mutableSet)
        assertTrue(result.set is LinkedHashSet<Int>)
    }

    class Sequences(
        val chars: CharArray, val bytes: ByteArray, val shorts: ShortArray, val ints: IntArray,
        val longs: LongArray, val floats: FloatArray, val doubles: DoubleArray, val booleans: BooleanArray,
        val array: Array<String?>, val arrayList: ArrayList<Int>, val list: List<Int>, val mutableList: MutableList<Int>,
        val collection: Collection<Int>, val iterable: Iterable<Int>, val set: Set<Int>, val mutableSet: MutableSet<Int>,
    )
}
