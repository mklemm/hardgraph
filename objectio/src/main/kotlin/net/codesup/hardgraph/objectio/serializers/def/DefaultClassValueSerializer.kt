package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import java.util.UUID

class DefaultClassValueSerializer<T:Any>(
    override val supportedClassLayout: ClassLayout<T>,
    val supertypeSerializers: List<Serializer<in T>>,
    val propertySerializers: List<PropertySerializer<T>>):
    Serializer<T> {

    override fun serialize(context: SerializerContext, value: T, sink: DataSink) {
        supertypeSerializers.forEach { it.serialize(context, value, sink) }
        propertySerializers.forEach { it.serialize(context, value, sink) }
    }

    override fun deserialize(
        context: SerializerContext,
        id: UUID,
        source: DataSource
    ): T = context.withLoadSession {
        val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
        deserializeProperties(context, source, builder)
        builder.build()
    }

    override fun <Child : T> deserializeProperties(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        supertypeSerializers.forEach { it.deserializeProperties(context, source, objectBuilder) }
        propertySerializers.forEach { it.deserialize(context, source, objectBuilder) }
    }

}

class DefaultClassValueSerializerFactory<T:Any>(): SerializerFactory<T> {
    override fun createSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>
    ): Serializer<T> {
        val supertypeSerializers = classLayout.supertypes.map { serializerContextBuilder.getOrCreateSerializer(it) }
        val propertySerializers = classLayout.propertyLayouts.map { it.createSerializer(serializerContextBuilder) }
        return DefaultClassValueSerializer(classLayout, supertypeSerializers, propertySerializers)
    }
}
