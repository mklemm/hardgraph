package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

interface ObjectBuilderFactory<T: Any> {
    fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: UUID): ObjectBuilder<T>
    fun resolveProperties():Set<KProperty1<T, *>>
}
