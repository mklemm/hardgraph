/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecStrategy
import net.codesup.hardgraph.objectio.codecs.SimpleCodecAdapterFactory
import net.codesup.hardgraph.objectio.codecs.SimpleCodecRegistry
import kotlin.reflect.KClass

/**
 * Selects a name-based codec for enum classes and the standard class codec factory for other
 * types.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultClassValueCodecStrategy: CodecStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): CodecFactory<T> {
        if (kClass.java.isEnum) return SimpleCodecAdapterFactory(SimpleCodecRegistry.enumCodec(kClass))
        return DefaultClassValueCodecFactory()
    }
}
