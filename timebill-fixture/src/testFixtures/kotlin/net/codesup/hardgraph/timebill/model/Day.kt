/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model


/** Immutable Timebill embedded value for Day. */
data class Day(
    val dayInMonth: Int,
    val totalMinutes: Int,
    val remark: String,
    val task: Task,
)
