/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import com.kscs.timebill.persistence.entities.*
import com.kscs.timebill.persistence.entities.DayBaseline as JpaDayBaseline
import net.codesup.hardgraph.timebill.model.DayBaseline
import jakarta.persistence.EntityManager
import net.codesup.hardgraph.core.codecs.BinaryValue
import net.codesup.hardgraph.core.meta.RevisionIdentifiable
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.timebill.model.*
import java.util.UUID

/** Converts one JPA persistence context, allocating one revision per source history. */
internal class TimebillGraph {
    private val revisions = mutableMapOf<UUID, VersionId>()
    private val records = mutableMapOf<VersionId, RevisionIdentifiable>()

    private fun revision(table: String, key: Any): VersionId {
        val history = UUID.nameUUIDFromBytes("timebill:$table:$key".encodeToByteArray())
        return revisions.getOrPut(history) { VersionId(history) }
    }

    fun read(em: EntityManager): Collection<RevisionIdentifiable> {
        em.createQuery("select e from CustomerEntity e", CustomerEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from InvoiceBuyer e", InvoiceBuyerEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from InvoiceMailJobEntity e", InvoiceMailJobEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from InvoiceSeller e", InvoiceSellerEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from MailCertificateEntity e", MailCertificateEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from ProjectEntity e", ProjectEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from RoleEntity e", RoleEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from TaskEntity e", TaskEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from TimesheetApprovalEntity e", TimesheetApprovalEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from TimesheetBaselineEntity e", TimesheetBaselineEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from TimesheetEntity e", TimesheetEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from UserEntity e", UserEntity::class.java).resultList.forEach { convert(it) }
        em.createQuery("select e from WorkspaceEntity e", WorkspaceEntity::class.java).resultList.forEach { convert(it) }
        return records.values
    }

    private fun convert(row: AddressEmbeddable): Address = Address(
        company = row.company,
        department = row.department,
        person = row.person,
        streetAddress = row.streetAddress,
        postalCode = row.postalCode,
        city = row.city,
    )

    private fun convert(row: CustomerEntity): Customer {
        val id = revision("CustomerEntity", row.id)
        return records.getOrPut(id) {
            Customer(
                id = id,
                sourceId = row.id,
                workspaceId = revision("WorkspaceEntity", row.workspace.id),
                number = row.number,
                name = row.name,
                invoiceBuyer = row.invoiceBuyer?.let(::convert),
                invoiceEmail = row.invoiceEmail,
                invoiceMailText = row.invoiceMailText,
                invoiceMailCc = row.invoiceMailCc,
                invoiceMailBcc = row.invoiceMailBcc,
                invoiceMailSubject = row.invoiceMailSubject,
                address = convert(row.address),
                projects = row.projects.map(::convert),
            )
        } as Customer
    }

    private fun convert(row: JpaDayBaseline): DayBaseline = DayBaseline(
        dayInMonth = row.dayInMonth,
        totalMinutes = row.totalMinutes,
        remark = row.remark,
        taskId = row.taskId,
        taskKey = row.taskKey,
        taskDescription = row.taskDescription,
        taskUnit = row.taskUnit,
        taskRate = row.taskRate,
    )

    private fun convert(row: DayEmbeddable): Day = Day(
        dayInMonth = row.dayInMonth,
        totalMinutes = row.totalMinutes,
        remark = row.remark,
        task = convert(row.task),
    )

    private fun convert(row: InvoiceBuyerEntity): InvoiceBuyer {
        val id = revision("InvoiceBuyerEntity", row.id)
        return records.getOrPut(id) {
            InvoiceBuyer(
                id = id,
                sourceId = row.id,
                version = row.version,
                countryCode = row.countryCode,
                electronicAddress = row.electronicAddress,
                electronicAddressScheme = row.electronicAddressScheme,
                reference = row.reference,
            )
        } as InvoiceBuyer
    }

    private fun convert(row: InvoiceMailJobEntity): InvoiceMailJob {
        val id = revision("InvoiceMailJobEntity", row.id)
        return records.getOrPut(id) {
            InvoiceMailJob(
                id = id,
                sourceId = row.id,
                workspaceId = row.workspaceId,
                requestedBy = row.requestedBy,
                invoiceNumber = row.invoiceNumber,
                requestDigest = row.requestDigest,
                createdAt = row.createdAt,
                state = row.state,
                payload = row.payload,
                reviewedPdf = row.reviewedPdf?.let(::BinaryValue),
            )
        } as InvoiceMailJob
    }

    private fun convert(row: InvoiceSellerEntity): InvoiceSeller {
        val id = revision("InvoiceSellerEntity", row.id)
        return records.getOrPut(id) {
            InvoiceSeller(
                id = id,
                sourceId = row.id,
                version = row.version,
                name = row.name,
                longName = row.longName,
                logoUri = row.logoUri,
                webAddress = row.webAddress,
                signatureUri = row.signatureUri,
                mailFooterHtml = row.mailFooterHtml,
                mailFooterText = row.mailFooterText,
                street = row.street,
                postalCode = row.postalCode,
                city = row.city,
                countryCode = row.countryCode,
                vatId = row.vatId,
                contactName = row.contactName,
                contactTitle = row.contactTitle,
                phone = row.phone,
                email = row.email,
                electronicAddress = row.electronicAddress,
                electronicAddressScheme = row.electronicAddressScheme,
                iban = row.iban,
                bankName = row.bankName,
                bic = row.bic,
                paymentTerms = row.paymentTerms,
                paymentDays = row.paymentDays,
            )
        } as InvoiceSeller
    }

    private fun convert(row: MailCertificateEntity): MailCertificate {
        val id = revision("MailCertificateEntity", row.id)
        return records.getOrPut(id) {
            MailCertificate(
                id = id,
                sourceId = row.id,
                version = row.version,
                workspace = convert(row.workspace),
                der = BinaryValue(row.der),
                fingerprint = row.fingerprint,
                subject = row.subject,
                issuer = row.issuer,
                emails = row.emails.toList().toSet(),
                validFrom = row.validFrom,
                validUntil = row.validUntil,
                importedAt = row.importedAt,
                importedBy = row.importedBy,
                sourceName = row.sourceName,
                enabled = row.enabled,
                trustedAtImport = row.trustedAtImport,
            )
        } as MailCertificate
    }

    private fun convert(row: ProjectEntity): Project {
        val id = revision("ProjectEntity", row.id)
        return records.getOrPut(id) {
            Project(
                id = id,
                sourceId = row.id,
                number = row.number,
                name = row.name,
                timesheetEmail = row.timesheetEmail,
                timesheetMailText = row.timesheetMailText,
                timesheetMailCc = row.timesheetMailCc,
                timesheetMailBcc = row.timesheetMailBcc,
                timesheetMailSubject = row.timesheetMailSubject,
                rate = row.rate,
                taxRate = row.taxRate,
                lastTimesheetNumber = row.lastTimesheetNumber,
                customerId = revision("CustomerEntity", row.customer.id),
                defaultTask = row.defaultTask?.let(::convert),
                timesheets = row.timesheets.map(::convert),
            )
        } as Project
    }

    private fun convert(row: RoleEntity): Role {
        val id = revision("RoleEntity", row.name)
        return records.getOrPut(id) {
            Role(
                id = id,
                name = row.name,
            )
        } as Role
    }

    private fun convert(row: TaskEntity): Task {
        val id = revision("TaskEntity", row.id)
        return records.getOrPut(id) {
            Task(
                id = id,
                sourceId = row.id,
                key = row.key,
                description = row.description,
                unit = row.unit,
                rate = row.rate,
                workspaceId = revision("WorkspaceEntity", row.workspace.id),
            )
        } as Task
    }

    private fun convert(row: TimesheetApprovalEntity): TimesheetApproval {
        val id = revision("TimesheetApprovalEntity", row.id)
        return records.getOrPut(id) {
            TimesheetApproval(
                id = id,
                sourceId = row.id,
                timesheetBaselineId = revision("TimesheetBaselineEntity", row.timesheetBaseline.id),
                isApproved = row.isApproved,
                rejectionReason = row.rejectionReason,
                timestamp = row.timestamp,
                digest = BinaryValue(row.digest),
                signedPdf = BinaryValue(row.signedPdf),
                user = convert(row.user),
                role = row.role,
                userName = row.userName,
                userEmail = row.userEmail,
            )
        } as TimesheetApproval
    }

    private fun convert(row: TimesheetBaselineEntity): TimesheetBaseline {
        val id = revision("TimesheetBaselineEntity", row.id)
        return records.getOrPut(id) {
            TimesheetBaseline(
                id = id,
                sourceId = row.id,
                timesheetId = revision("TimesheetEntity", row.timesheet.id),
                timestamp = row.timestamp,
                number = row.number,
                year = row.year,
                monthInYear = row.monthInYear,
                version = row.version,
                projectId = revision("ProjectEntity", row.project.id),
                days = row.days.map(::convert),
                digest = BinaryValue(row.digest),
                approvals = row.approvals.map(::convert),
            )
        } as TimesheetBaseline
    }

    private fun convert(row: TimesheetEntity): Timesheet {
        val id = revision("TimesheetEntity", row.id)
        return records.getOrPut(id) {
            Timesheet(
                id = id,
                sourceId = row.id,
                number = row.number,
                year = row.year,
                monthInYear = row.monthInYear,
                version = row.version,
                updateSequence = row.updateSequence,
                projectId = revision("ProjectEntity", row.project.id),
                days = row.days.map(::convert),
                baselines = row.baselines.map(::convert),
            )
        } as Timesheet
    }

    private fun convert(row: UserEntity): User {
        val id = revision("UserEntity", row.id)
        return records.getOrPut(id) {
            User(
                id = id,
                sourceId = row.id,
                workspaceId = revision("WorkspaceEntity", row.workspace.id),
                name = row.name,
                email = row.email,
                version = row.version,
                roles = row.roles.map(::convert).toSet(),
                password = BinaryValue(row.password),
                passwordSalt = BinaryValue(row.passwordSalt),
            )
        } as User
    }

    fun convert(row: WorkspaceEntity): Workspace {
        val id = revision("WorkspaceEntity", row.id)
        return records.getOrPut(id) {
            Workspace(
                id = id,
                sourceId = row.id,
                name = row.name,
                slug = row.slug,
                mailSigningIdentity = row.mailSigningIdentity,
                pdfSigningIdentity = row.pdfSigningIdentity,
                invoiceSeller = convert(row.invoiceSeller),
                customers = row.customers.map(::convert),
                tasks = row.tasks.map(::convert),
                users = row.users.map(::convert),
            )
        } as Workspace
    }
}

/** Converts a complete in-memory workspace using the same identities and relationships as the importer. */
fun WorkspaceEntity.toTimebillWorkspace(): Workspace = TimebillGraph().convert(this)
