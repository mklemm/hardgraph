/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.stream

import net.codesup.hardgraph.core.DataSource
import java.io.DataInputStream
import java.io.InputStream

/**
 * Reads Hardgraph’s binary representation from an input stream and closes the underlying stream
 * when closed.
 *
 * @author Mirko Klemm 2026-11-21
 *
 * @property input Source stream closed when this source is closed.
 */
class StreamDataSource(val input: InputStream) : AutoCloseable, DataSource by DataInputDataSource(DataInputStream(input)) {
    /** Closes the underlying input stream. */
    override fun close() {
        input.close()
    }
}
