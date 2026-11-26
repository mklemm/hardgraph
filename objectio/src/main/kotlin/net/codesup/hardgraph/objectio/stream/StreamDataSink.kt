package net.codesup.hardgraph.objectio.stream

import net.codesup.hardgraph.objectio.DataSink
import java.io.DataOutputStream
import java.io.OutputStream

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class StreamDataSink(val output: OutputStream): AutoCloseable, DataSink by DataOutputDataSink(DataOutputStream(output)) {
    override fun close() {
        output.close()
    }
}
