/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

/** A decoded slot and the resolved type argument used to read it, including for null values. */
data class DecodedValue<T : Any>(val argument: CodecArgument<T>, val value: T?) : DecodedContent
