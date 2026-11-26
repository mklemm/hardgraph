/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.buffer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.HexFormat
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Checks binary reads and writes against byte-buffer position, byte order, and payload
 * boundaries.
 */
class ByteBufferObjectIoTest {
    @Test
    fun stringsAndUuidsMatchWireFormat() {
        val uuid = UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210")
        val string = "é😀\u0000"
        val expected = HexFormat.of().parseHex(
            "00000007c3a9f09f988000" +
                "0123456789abcdeffedcba9876543210" +
                "010123456789abcdeffedcba9876543210"
        )

        val output = ByteBuffer.allocate(expected.size)
        val sink = ByteBufferDataSink(output)
        sink.putString(string)
            .putUuid(uuid)
            .putNullableUuid(uuid)
        assertEquals(expected.size, output.position())
        assertContentEquals(expected, output.array())

        val input = ByteBuffer.wrap(expected)
        val source = ByteBufferDataSource(input)
        assertEquals(string, source.getString())
        assertEquals(uuid, source.getUuid())
        assertEquals(uuid, source.getNullableUuid())
        assertEquals(0, input.remaining())
    }

    @Test
    fun nullableValuesPrefixTheirPayloadsWithOneByte() {
        val expected = HexFormat.of().parseHex("000100017856341201c3a9")
        val buffer = ByteBuffer.allocateDirect(expected.size).order(ByteOrder.LITTLE_ENDIAN)
        ByteBufferDataSink(buffer)
            .putNullableString(null)
            .putNullableBoolean(false)
            .putNullableUInt(0x12345678u)
            .putNullableBytes(byteArrayOf(0xc3.toByte(), 0xa9.toByte()))
        buffer.flip()

        val actual = ByteArray(buffer.remaining())
        buffer.get(buffer.position(), actual)
        assertContentEquals(expected, actual)

        val source = ByteBufferDataSource(buffer)
        assertNull(source.getNullableString())
        assertEquals(false, source.getNullableBoolean())
        assertEquals(0x12345678u, source.getNullableUInt())
        assertContentEquals(byteArrayOf(0xc3.toByte(), 0xa9.toByte()), source.getNullableBytes(2))
        assertEquals(0, buffer.remaining())
    }
}
