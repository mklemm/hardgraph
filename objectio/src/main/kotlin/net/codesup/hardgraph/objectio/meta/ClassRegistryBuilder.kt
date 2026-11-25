package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.IdentityManagerFactory
import net.codesup.hardgraph.objectio.codecs.CodecStrategy
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.SimpleCodecAdapterFactory
import net.codesup.hardgraph.objectio.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecStrategy
import net.codesup.hardgraph.objectio.codecs.impl.ReferenceTableIdentityManager
import net.codesup.hardgraph.objectio.codecs.impl.ReferenceTableIdentityManagerFactory
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import java.util.*
import kotlin.reflect.KClass

class ClassRegistryBuilder(val history: StoredClassRegistry? = null) {

    internal companion object {
        fun fromStored(history: StoredClassRegistry) = ClassRegistryBuilder(history).apply {
            // Pre-populate builder with persistent data
            history.currentLayouts().values.forEach { version ->
                    /* Currently, matching with procedural configuration of a class layout can only happen
                                        by class name. So, class renames are not yet supported.
                                        Later, we could introduce a declarative upgrade mechanism, where the DSL builder code
                                        could have constructs to specify a previous class name or the history UUID directly.
                                        So, for now, lets init the class by name here...*/
                    val kClass = loadClass<Any>(version.layout.className)
                    classes[kClass] = ClassLayoutBuilder.fromStored(this, kClass,version)
                }
            }

    }

    private val classes = mutableMapOf<KClass<*>, ClassLayoutBuilder<*>>()

    internal var identityManagerFactory: IdentityManagerFactory = ReferenceTableIdentityManagerFactory()
    internal var objectBuilderStrategy: ObjectBuilderStrategy = ValueConstructorObjectBuilderStrategy()
    internal var codecStrategy: CodecStrategy = DefaultClassValueCodecStrategy()

    internal fun <T : Any> classLayoutBuilder(kClass: KClass<T>, fixedId: UUID? = null): ClassLayoutBuilder<T> {
        val builder = classes.getOrPut(kClass) { ClassLayoutBuilder(this, UUID.randomUUID(), kClass) }
        fixedId?.let(builder::useFixedId)
        check(builder.kClass == kClass)
        @Suppress("UNCHECKED_CAST")
        return builder as ClassLayoutBuilder<T>
    }

    fun identityManagerFactory(identityManagerFactory: IdentityManagerFactory): ClassRegistryBuilder {
        this.identityManagerFactory = identityManagerFactory
        return this
    }

    fun objectBuilderStrategy(objectBuilderStrategy: ObjectBuilderStrategy): ClassRegistryBuilder {
        this.objectBuilderStrategy = objectBuilderStrategy
        return this
    }

    fun codecStrategy(codecStrategy: CodecStrategy): ClassRegistryBuilder {
        this.codecStrategy = codecStrategy
        return this
    }

    fun <T : Any> referenceClass(kClass: KClass<T>, fixedId:UUID? = null, block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        classLayoutBuilder(kClass, fixedId).kind(TypeKind.ReferenceType).apply(block)

    inline fun <reified T : Any> referenceClass(fixedId: UUID? = null, noinline block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        referenceClass(T::class, fixedId, block)

    fun referenceClasses(vararg kClasses: KClass<*>, block: ClassLayoutBuilder<*>.() -> Unit = {}): Unit {
        kClasses.forEach { kClass -> referenceClass(kClass, null, block) }
    }

    fun <T : Any> valueClass(kClass: KClass<T>, fixedId: UUID? = null, block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        classLayoutBuilder(kClass, fixedId).kind(TypeKind.ValueType).apply(block)

    inline fun <reified T : Any> valueClass(fixedId: UUID? = null, noinline block: ClassLayoutBuilder<T>.() -> Unit = {}): ClassLayoutBuilder<T> =
        valueClass(T::class, fixedId, block)

    fun valueClasses(vararg kClasses: KClass<*>, block: ClassLayoutBuilder<*>.() -> Unit = {}) {
        kClasses.forEach { kClass ->
            val cls = kClass as KClass<Any>
            valueClass(kClass, null, block)
        }
    }

    fun simpleValueClasses(block: SimpleCodecRegistry.() -> Unit) {
        SimpleCodecRegistry.build(block).codecs.values.forEach { codec ->
            registerSimpleCodec(codec, TypeKind.ValueType)
        }
    }

    fun simpleReferenceClasses(block: SimpleCodecRegistry.() -> Unit) {
        SimpleCodecRegistry.build(block).codecs.values.forEach { codec ->
            registerSimpleCodec(codec, TypeKind.ReferenceType)
        }
    }

    private fun <T : Any> registerSimpleCodec(codec: SimpleCodecRegistry.SimpleCodec<T>, kind: TypeKind) {
        classLayoutBuilder(codec.type, null)
            .kind(kind)
            .setCodecFactory(SimpleCodecAdapterFactory(codec))
    }

    fun <T : Any> type(kClass: KClass<T>, fixedId: UUID? = null, block: ClassLayoutBuilder<T>.() -> Unit): ClassLayoutBuilder<T> =
        classLayoutBuilder(kClass, fixedId).apply(block)

    inline fun <reified T : Any> type(fixedId: UUID? = null, noinline block: ClassLayoutBuilder<T>.() -> Unit): ClassLayoutBuilder<T> =
        type(T::class, fixedId, block)

    fun types(vararg kClasses: KClass<*>, block: ClassLayoutBuilder<*>.() -> Unit) {
        kClasses.forEach { kClass -> type(kClass, null, block) }
    }

    fun build(): ClassRegistry {
        while (true) {
            val layouts = mutableListOf<ClassLayout<*>>()
            while (layouts.size < classes.size) {
                // Properties can register additional layouts while the graph is being built.
                classes.values.drop(layouts.size).mapTo(layouts) { it.build() }
            }
            // A changed ID can also change the stored shape of any layout that refers to it.
            // Each restored layout can advance only once, so cyclic references still converge.
            var changed = false
            for (layout in layouts) {
                if (classes.getValue(layout.kClass).advanceVersion(layout)) changed = true
            }
            if (!changed) return ClassRegistry(layouts, history)
        }
    }

}
