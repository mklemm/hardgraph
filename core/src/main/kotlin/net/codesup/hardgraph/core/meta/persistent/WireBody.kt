/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

/**
 * Describes the ordered bytes of a payload body, including field slots, container elements, enum
 * symbols, or a custom format.
 */
sealed interface WireBody {
    /**
     * @property slots Physical field slots in stream order, including inherited fields.
     */
    data class Fields(val slots: List<WireSlot>) : WireBody
    /**
     * @property root Content tree with each leaf reduced to its physical wire slot.
     */
    data class Content(val root: net.codesup.hardgraph.core.meta.persistent.Content<WireSlot>) : WireBody
    /**
     * @property symbols Enum names accepted by this wire layout.
     */
    data class EnumByName(val symbols: List<String>) : WireBody
    /**
     * @property format Named and versioned format whose codec interprets the payload.
     */
    data class Codec(val format: PayloadEncoding.Codec) : WireBody
}
