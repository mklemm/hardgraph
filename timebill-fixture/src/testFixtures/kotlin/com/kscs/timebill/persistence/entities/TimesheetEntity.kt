/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID

/** Timebill field-access mapping for TimesheetEntity. */
open class TimesheetEntity {
    open lateinit var id: UUID
    open var number: Int = 0
    open var year: Int = 0
    open var monthInYear: Int = 0
    open var version: Int = 0
    open var updateSequence: Long = 0
    open lateinit var project: ProjectEntity
    open lateinit var days: MutableList<DayEmbeddable>
    open lateinit var baselines: MutableList<TimesheetBaselineEntity>

    init {
        days = mutableListOf()
        baselines = mutableListOf()
    }
}
