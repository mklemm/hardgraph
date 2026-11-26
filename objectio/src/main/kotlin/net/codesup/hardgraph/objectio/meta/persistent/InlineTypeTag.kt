/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

/**
 * Specifies whether an inline payload carries the exact runtime layout ID needed for polymorphic
 * decoding.
 */
enum class InlineTypeTag { None, RuntimeLayoutVersionId }
