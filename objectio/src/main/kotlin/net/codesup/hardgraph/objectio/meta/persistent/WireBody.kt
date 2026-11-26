/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

/**
 * Describes the ordered bytes of a payload body, including field slots, container elements, enum
 * symbols, or a custom format.
 */
sealed interface WireBody {
    data class Fields(val slots: List<WireSlot>) : WireBody
    data class Sequence(val element: WireSlot) : WireBody
    data class MapEntries(val key: WireSlot, val value: WireSlot) : WireBody
    data class EnumByName(val symbols: List<String>) : WireBody
    data class Codec(val format: PayloadEncoding.Codec) : WireBody
}
