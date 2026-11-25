package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import kotlin.reflect.KProperty1

interface ObjectBuilderFactory<T: Any> : LayoutComponent {
    fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: VersionId): ObjectBuilder<T>
    fun resolveProperties():Set<KProperty1<T, *>>
}
