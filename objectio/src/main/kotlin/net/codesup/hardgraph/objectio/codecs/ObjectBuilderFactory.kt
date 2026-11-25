package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import kotlin.reflect.KProperty1

interface ObjectBuilderFactory<T: Any> : LayoutComponent {
    fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: VersionId): ObjectBuilder<T>
    /** Check the actual JVM properties that will receive decoded values, in stored field order. */
    fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {}

    fun resolveProperties():Set<KProperty1<T, *>>
}
