/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio

/** A wire length or count is inconsistent with the record framing. */
class InvalidRecordLengthException(message: String) : IllegalArgumentException(message)
