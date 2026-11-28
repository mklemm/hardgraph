/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

/**
 * A wire length or count is inconsistent with the record framing.
 *
 * @param message Explanation of the invalid length or unexpected payload boundary.
 */
class InvalidRecordLengthException(message: String) : IllegalArgumentException(message)
