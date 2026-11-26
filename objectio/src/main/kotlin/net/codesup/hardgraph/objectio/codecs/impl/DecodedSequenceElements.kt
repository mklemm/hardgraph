/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import kotlin.reflect.KClass

/** Carries the delegate's element type even when there are no decoded elements. */
internal class DecodedSequenceElements : ArrayList<Any?>() {
    var elementClass: KClass<*>? = null
}
