/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import org.h2.mvstore.MVStore
import org.h2.mvstore.SingleFileStore
import org.h2.mvstore.WriteBuffer
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

/** Supplements H2's small-buffer pool with one exclusively owned spare for larger chunks. */
internal class ChunkBufferFileStore(pageSplitSizeBytes: Int) :
    SingleFileStore(mapOf("pageSplitSize" to pageSplitSizeBytes)) {
    private val spare = AtomicReference<WriteBuffer>()

    override fun getWriteBuffer(): WriteBuffer {
        val buffer = spare.getAndSet(null) ?: return super.getWriteBuffer()
        // WriteBuffer.clear() can revert to its smaller backing buffer after a large write.
        buffer.buffer.clear()
        return buffer
    }

    override fun releaseWriteBuffer(buffer: WriteBuffer) {
        when (buffer.capacity()) {
            in 0..H2_POOL_LIMIT -> super.releaseWriteBuffer(buffer)
            in (H2_POOL_LIMIT + 1)..LARGE_BUFFER_LIMIT -> spare.compareAndSet(null, buffer)
        }
    }

    override fun close() {
        try {
            super.close()
        } finally {
            spare.set(null)
        }
    }

    private companion object {
        const val H2_POOL_LIMIT = 4 * 1024 * 1024
        const val LARGE_BUFFER_LIMIT = 16 * 1024 * 1024
    }
}

/** Opens the custom file store and transfers close ownership to MVStore. */
internal fun MVStore.Builder.openWithChunkBufferReuse(path: Path, pageSplitSizeBytes: Int): MVStore {
    val file = ChunkBufferFileStore(pageSplitSizeBytes)
    try {
        file.open(path.toString(), false, null)
        return pageSplitSize(pageSplitSizeBytes).adoptFileStore(file).open()
    } catch (failure: Throwable) {
        runCatching { file.close() }.exceptionOrNull()?.let(failure::addSuppressed)
        throw failure
    }
}
