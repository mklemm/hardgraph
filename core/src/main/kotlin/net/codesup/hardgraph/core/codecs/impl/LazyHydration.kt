/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import java.lang.reflect.InvocationTargetException
import java.util.function.Supplier
import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.javaConstructor

/** Runtime binding for the synthetic members emitted by the build-time enhancer. */
internal class LazyHydration private constructor(type: KClass<*>) {
    private val javaType = type.java
    private val slots = javaType.getDeclaredField("\$hardgraph\$slots").apply {
        check(isSynthetic && this.type == Supplier::class.java.arrayType() && trySetAccessible())
    }
    private val primary = requireNotNull(type.primaryConstructor)
    private val javaPrimary = requireNotNull(primary.javaConstructor)
    private val constructor = javaType.getDeclaredConstructor(
        *javaPrimary.parameterTypes, slots.type
    ).apply { check(isSynthetic && trySetAccessible()) }
    private val indices = primary.parameters.mapIndexedNotNull { index, parameter ->
        val name = parameter.name ?: return@mapIndexedNotNull null
        val method = try {
            javaType.getDeclaredMethod("\$hardgraph\$read\$$name")
        } catch (_: NoSuchMethodException) {
            return@mapIndexedNotNull null
        }
        if (method.isSynthetic) name to index else null
    }.toMap()

    fun supports(name: String): Boolean = name in indices

    fun readSlot(owner: Any, name: String): DeferredReference<*>? {
        val index = indices[name] ?: return null
        if (owner.javaClass != javaType) return null
        return (slots.get(owner) as Array<*>?)?.get(index) as? DeferredReference<*>
    }

    fun <T : Any> construct(
        primary: kotlin.reflect.KFunction<T>,
        values: Map<KParameter, Any?>,
        deferred: Map<KParameter, DeferredReference<*>>,
    ): T {
        if (deferred.isEmpty()) return primary.callBy(values)
        // Older layouts can omit a parameter with a declared default. Let Kotlin evaluate it.
        if (primary.parameters.any { it !in values && it !in deferred }) {
            return primary.callBy(values + deferred.mapValues { it.value.get() })
        }
        val suppliers = Array<Supplier<*>?>(primary.parameters.size) { deferred[primary.parameters[it]] }
        val arguments = primary.parameters.map { values[it] }.toTypedArray()
        try {
            @Suppress("UNCHECKED_CAST")
            return constructor.newInstance(*arguments, suppliers) as T
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }

    companion object {
        private val bindings = object : ClassValue<LazyHydration?>() {
            override fun computeValue(type: Class<*>): LazyHydration? =
                try {
                    LazyHydration(type.kotlin)
                } catch (_: NoSuchFieldException) {
                    null
                } catch (_: NoSuchMethodException) {
                    null
                }
        }

        fun forClass(type: KClass<*>): LazyHydration? = bindings.get(type.java)
    }
}
