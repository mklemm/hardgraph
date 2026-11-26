/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

/** Encodes and decodes a non-null value payload. */
interface ValueCodec<T : Any> : Codec<T>
