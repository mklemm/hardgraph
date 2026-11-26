/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.VersionId
import org.h2.mvstore.WriteBuffer
import org.h2.mvstore.type.BasicDataType
import java.nio.ByteBuffer
import java.util.Arrays
import java.util.UUID

/** Fixed-width keys sorted by unsigned lexicographic byte order. */
class VersionKeyType : BasicDataType<ByteArray>() {
    override fun compare(a: ByteArray, b: ByteArray): Int = Arrays.compareUnsigned(a, b)

    override fun getMemory(key: ByteArray): Int = KEY_SIZE

    override fun write(buffer: WriteBuffer, key: ByteArray) {
        require(key.size == KEY_SIZE) { "Expected a $KEY_SIZE-byte version key" }
        buffer.put(key)
    }

    override fun read(buffer: ByteBuffer): ByteArray = ByteArray(KEY_SIZE).also { buffer.get(it) }

    override fun createStorage(size: Int): Array<ByteArray?> = arrayOfNulls(size)

    internal companion object {
        private const val KEY_SIZE = 32

        fun encode(id: VersionId): ByteArray = ByteBuffer.allocate(KEY_SIZE)
            .putLong(id.objectId.mostSignificantBits)
            .putLong(id.objectId.leastSignificantBits)
            .putLong(id.revisionId.mostSignificantBits)
            .putLong(id.revisionId.leastSignificantBits)
            .array()

        fun upperBound(objectId: UUID): ByteArray = ByteBuffer.allocate(KEY_SIZE)
            .putLong(objectId.mostSignificantBits).putLong(objectId.leastSignificantBits)
            .putLong(-1L).putLong(-1L).array()

        fun decode(key: ByteArray): VersionId = ByteBuffer.wrap(key).let {
            VersionId(UUID(it.long, it.long), UUID(it.long, it.long))
        }
    }
}
