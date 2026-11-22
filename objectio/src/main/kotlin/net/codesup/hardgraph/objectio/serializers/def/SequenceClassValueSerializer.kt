package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.inlineObjectId
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberFunctions
import kotlin.reflect.full.memberProperties

internal class SequenceClassValueSerializer<C : Any, E: Any>(
    override val supportedClassLayout: ClassLayout<C>,
    private val elementSerializer: ElementSerializer<C,E>,
) : Serializer<C> {
    val sizeFunction = requireNotNull((supportedClassLayout.kClass.memberProperties.firstOrNull {
        it.name in setOf("length", "size") && (it.returnType.classifier as? KClass<Int>) == Int::class
    } as? KProperty1<C,Int>)?.getter as? C.()->Int ?: (supportedClassLayout.kClass.memberFunctions.firstOrNull {
        it.name in setOf("length", "size", "count") && (it.returnType.classifier as? KClass<Int>) == Int::class
    } as C.() -> Int)) {
        "Collection type ${supportedClassLayout.kClass.qualifiedName} has no way to determine element count"
    }

    override fun serialize(context: SerializerContext, value: C, sink: DataSink) {
        sink.putInt(sizeFunction(value))
        (value as Iterable<E>).forEach { element ->
            elementSerializer.serialize(context, element, sink)
        }
    }

    override fun deserialize(context: SerializerContext, id: UUID, source: DataSource): C = context.withLoadSession {
        val objectBuilder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
        deserializeProperties(context, source, objectBuilder)
        objectBuilder.build()
    }

    override fun <Child : C> deserializeProperties(
        context: SerializerContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
    ) {
        val length = source.getInt()
        val list = ArrayList<Any>(length)
        for(i in 0 until length) {
            elementSerializer.deserialize(context, source, objectBuilder)
        }
    }

}
