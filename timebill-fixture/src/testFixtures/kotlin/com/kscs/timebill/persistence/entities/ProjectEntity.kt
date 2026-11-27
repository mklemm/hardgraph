/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.math.BigDecimal

/** Timebill field-access mapping for ProjectEntity. */
open class ProjectEntity {
    open lateinit var id: UUID
    open var number: Int = 0
    open lateinit var name: String
    open lateinit var timesheetEmail: String
    open lateinit var timesheetMailText: String
    open lateinit var timesheetMailCc: String
    open lateinit var timesheetMailBcc: String
    open lateinit var timesheetMailSubject: String
    open lateinit var rate: BigDecimal
    open lateinit var taxRate: BigDecimal
    open var lastTimesheetNumber: Int = 0
    open lateinit var customer: CustomerEntity
    open var defaultTask: TaskEntity? = null
    open lateinit var timesheets: MutableList<TimesheetEntity>

    init {
        timesheets = mutableListOf()
    }
}
