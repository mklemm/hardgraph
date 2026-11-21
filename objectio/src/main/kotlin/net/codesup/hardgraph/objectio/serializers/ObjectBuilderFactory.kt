package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

interface ObjectBuilderFactory<T: Any> {
    fun objectBuilder(classLayout: ClassLayout<T>, serializerContext: SerializerContext, id: UUID): ObjectBuilder<T>
}
