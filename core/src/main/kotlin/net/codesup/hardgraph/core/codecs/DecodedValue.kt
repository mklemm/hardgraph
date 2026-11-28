/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

/**
 * A decoded slot and the resolved type argument used to read it, including for null values.
 *
 * @property argument Bound wire type and codec used to read this slot.
 * @property value Decoded slot value, including null when the presence marker indicates absence.
 */
data class DecodedValue<T : Any>(val argument: CodecArgument<T>, val value: T?) : DecodedContent
