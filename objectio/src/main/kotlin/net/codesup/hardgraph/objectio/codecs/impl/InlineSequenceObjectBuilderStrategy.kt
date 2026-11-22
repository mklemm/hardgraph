package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.CodecContext
import java.util.*
import kotlin.reflect.KClass

object InlineSequenceObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> {
        return object : ObjectBuilderFactory<T> {
            override fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: UUID): ObjectBuilder<T> =
                InlineSequenceObjectBuilder(kClass)
        }
    }
}

