/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.stream

import net.codesup.hardgraph.core.DataSink
import java.io.DataOutputStream
import java.io.OutputStream

/**
 * Writes Hardgraph’s binary representation to an output stream and closes the underlying stream
 * when closed.
 *
 * @author Mirko Klemm 2026-11-21
 *
 * @property output Destination stream closed when this sink is closed.
 */
class StreamDataSink(val output: OutputStream): AutoCloseable, DataSink by DataOutputDataSink(DataOutputStream(output)) {
    /** Closes the underlying output stream. */
    override fun close() {
        output.close()
    }
}
