package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import kotlin.reflect.KClass

class TypeRefLayout<P : Any, T : Any>(val type: TypeRef<T>) {
    internal fun bind(context: CodecContext, arguments: List<CodecArgument<*>>, expectedClass: KClass<*>): CodecArgument<T> =
        context.bindArgument(type, arguments, expectedClass)
}
