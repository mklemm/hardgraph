package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.Project
import java.math.BigDecimal
import java.util.UUID
import kotlin.uuid.toKotlinUuid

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
    // Persistent high-water mark: deleting a timesheet never makes its number reusable.
    open var lastTimesheetNumber: Int = 0
    open lateinit var customer: CustomerEntity
    open var defaultTask: TaskEntity? = null
    open lateinit var timesheets: MutableList<TimesheetEntity>

    init {
        timesheets = mutableListOf()
    }

    fun snapshot() = Project(
        id.toKotlinUuid(), number, name,
        rate.toDouble(), taxRate.toDouble(),
        timesheets.sortedWith(compareByDescending<TimesheetEntity> { it.year }.thenByDescending { it.monthInYear })
            .map { it.snapshot() }, defaultTask?.id?.toKotlinUuid(), lastTimesheetNumber, timesheetEmail, timesheetMailText, timesheetMailCc, timesheetMailBcc, timesheetMailSubject
    )
}
