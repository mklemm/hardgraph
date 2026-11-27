package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.TimePeriod
import com.kscs.timebill.model.Timesheet
import com.kscs.timebill.monthFormatter
import com.kscs.timebill.standardDateFormatter
import jakarta.persistence.Transient
import java.time.LocalDate
import java.util.*
import kotlin.uuid.toKotlinUuid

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

    @get:Transient
    val timePeriod: TimePeriod
        get() {
            val timeMonth = java.time.YearMonth.of(year, monthInYear)
            val lastDay = timeMonth.lengthOfMonth()
            return TimePeriod(
                LocalDate.of(year, monthInYear, 1).format(standardDateFormatter),
                LocalDate.of(year, monthInYear, lastDay).format(standardDateFormatter),
                timeMonth.format(monthFormatter)
            )
        }

    fun baseline() = TimesheetBaselineEntity(this)

    fun snapshot() =
        Timesheet(
            id.toKotlinUuid(),
            number,
            year,
            monthInYear,
            days.sortedBy { it.dayInMonth }
                .map { it.snapshot() },
            version,
            baselines.takeIf { it.isNotEmpty() }?.sortedBy { it.timestamp }?.map { it.snapshot() }
        )

    fun approveOrReject(
        user: UserEntity,
        role: String,
        isApproved: Boolean,
        reason: String?,
        baseline: TimesheetBaselineEntity = baseline()
    ) = TimesheetApprovalEntity(
        baseline,
        user,
        role,
        isApproved,
        reason,
    )
}
