package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

interface ObjectBuilderFactory<T: Any> {
    fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: UUID): ObjectBuilder<T>
}
