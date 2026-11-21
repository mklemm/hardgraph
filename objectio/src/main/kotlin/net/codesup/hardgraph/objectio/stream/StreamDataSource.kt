package net.codesup.hardgraph.objectio.stream

import net.codesup.hardgraph.objectio.DataSource
import java.io.DataInputStream
import java.io.InputStream

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class StreamDataSource(val input: InputStream) : AutoCloseable, DataSource by DataInputDataSource(DataInputStream(input)) {
    override fun close() {
        input.close()
    }
}
