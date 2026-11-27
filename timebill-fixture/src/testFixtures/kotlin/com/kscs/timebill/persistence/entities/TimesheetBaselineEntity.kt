/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.time.OffsetDateTime

/** Timebill field-access mapping for TimesheetBaselineEntity. */
open class TimesheetBaselineEntity {
    open lateinit var id: UUID
    open lateinit var timesheet: TimesheetEntity
    open lateinit var timestamp: OffsetDateTime
    open var number: Int = 0
    open var year: Int = 0
    open var monthInYear: Int = 0
    open var version: Int = 0
    open lateinit var project: ProjectEntity
    open lateinit var days: MutableList<DayBaseline>
    open lateinit var digest: ByteArray
    open lateinit var approvals: MutableList<TimesheetApprovalEntity>

    init {
        id = UUID.randomUUID()
        timestamp = OffsetDateTime.now(java.time.ZoneOffset.UTC)
        days = mutableListOf()
        approvals = mutableListOf()
    }
}
