/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.math.BigDecimal

/** Timebill field-access mapping for DayBaseline. */
open class DayBaseline {
    open var dayInMonth: Int = 0
    open var totalMinutes: Int = 0
    open lateinit var remark: String
    open lateinit var taskId: UUID
    open lateinit var taskKey: String
    open lateinit var taskDescription: String
    open lateinit var taskUnit: String
    open lateinit var taskRate: BigDecimal
}
