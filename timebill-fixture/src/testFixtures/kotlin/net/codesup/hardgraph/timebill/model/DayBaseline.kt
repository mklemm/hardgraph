/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import java.math.BigDecimal

/** Immutable Timebill embedded value for DayBaseline. */
data class DayBaseline(
    val dayInMonth: Int,
    val totalMinutes: Int,
    val remark: String,
    val taskId: UUID,
    val taskKey: String,
    val taskDescription: String,
    val taskUnit: String,
    val taskRate: BigDecimal,
)
