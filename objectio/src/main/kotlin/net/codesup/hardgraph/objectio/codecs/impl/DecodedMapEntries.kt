/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import kotlin.reflect.KClass

/** Carries the key type for factories that need it when no entries were decoded. */
internal class DecodedMapEntries : LinkedHashMap<Any?, Any?>() {
    var keyClass: KClass<*>? = null
}
