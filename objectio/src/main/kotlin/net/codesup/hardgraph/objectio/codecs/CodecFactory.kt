/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import kotlin.reflect.KClass

/**
 * Builds a codec for a specific class layout and describes the payload encoding that the layout
 * publishes.
 */
interface CodecFactory<T : Any> : LayoutComponent {
    fun payloadEncoding(type: KClass<T>, sequence: Boolean): PayloadEncoding

    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T>
}
