package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.BaselineSummary
import com.kscs.timebill.model.TimePeriod
import com.kscs.timebill.model.Timesheet
import com.kscs.timebill.model.TimesheetBaseline
import com.kscs.timebill.monthFormatter
import com.kscs.timebill.persistence.secureHash
import com.kscs.timebill.standardDateFormatter
import jakarta.persistence.Transient
import net.codesup.util.basen.AnyBaseEncoder
import java.io.DataOutput
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.*
import kotlin.uuid.toKotlinUuid

/**
 * Immutable business snapshot once returned by TimesheetEntity.baseline(). Approval
 * decisions are separate entities referencing this snapshot. The constructor
 * computes the digest when creating a snapshot.
 *
 * @author Mirko Klemm 2026-11-12
 *
 */
open class TimesheetBaselineEntity() {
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
        timestamp = OffsetDateTime.now(ZoneOffset.UTC)
        days = mutableListOf()
        approvals = mutableListOf()
    }

    constructor(timesheet: TimesheetEntity) : this() {
        this.timesheet = timesheet
        number = timesheet.number
        year = timesheet.year
        monthInYear = timesheet.monthInYear
        version = timesheet.version
        project = timesheet.project
        days = timesheet.days.map { it.baseline() }.toMutableList()
        digest = secureHash(::hashFields)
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

    fun hashFields(output: DataOutput) {
        output.writeLong(timestamp.toEpochSecond())
        output.writeInt(timestamp.nano)
        output.writeInt(version)
        output.writeInt(number)
        output.writeInt(year)
        output.writeInt(monthInYear)
        days.sortedBy { it.dayInMonth }.forEach { day ->
            day.hashFields(output)
        }
    }


    fun asTimesheet(): Timesheet {
        return Timesheet(
            id.toKotlinUuid(), number, year, monthInYear, days.map { it.asDay() }, version
        )
    }

    fun summary(): BaselineSummary {
        val customer = project.customer
        return BaselineSummary(
            id.toKotlinUuid(), timesheet.id.toKotlinUuid(),
            customer.number,
            customer.name,
            project.number,
            project.name,
            number, year, monthInYear,
            version,
            timestamp.withOffsetSameInstant(ZoneOffset.UTC).toString()
        )
    }

    fun snapshot(): TimesheetBaseline = TimesheetBaseline(
        id.toKotlinUuid(),
        timesheet.id.toKotlinUuid(),
        timestamp.withOffsetSameInstant(ZoneOffset.UTC).toString(),
        number, year, monthInYear,
        version,
        project.id.toKotlinUuid(),
        days.sortedBy { it.dayInMonth }.map { it.asDay() },
        approvals.sortedBy { it.timestamp }.map { it.snapshot() },
        AnyBaseEncoder.BASE_62.encode(digest)
    )
}
