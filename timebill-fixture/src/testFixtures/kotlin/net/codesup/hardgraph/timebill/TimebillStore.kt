/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.timebill.model.*
import com.kscs.timebill.model.InvoiceMailState
import net.codesup.hardgraph.core.codecs.BinaryValue

/** Opens the Timebill model with constructor-built entities and inline JPA value types. */
fun ByteStore.timebillStore(configure: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    timebillStore(SchemaPublicationMode.Automatic, configure)

fun ByteStore.timebillStore(publicationMode: SchemaPublicationMode, configure: ClassRegistryBuilder.() -> Unit = {}): ObjectStore = objectStore(publicationMode) {
    registerTimebillModel()
    configure()
}

/** Registers the immutable Timebill entities, inline values and their codecs. */
fun ClassRegistryBuilder.registerTimebillModel(lazyReferences: Boolean = true) {
    referenceClass<Workspace> {
        property(Workspace::invoiceSeller) { if (lazyReferences) lazyResolution() }
        property(Workspace::customers) { if (lazyReferences) lazyResolution() }
        property(Workspace::tasks) { if (lazyReferences) lazyResolution() }
        property(Workspace::users) { if (lazyReferences) lazyResolution() }
    }
    referenceClass<Customer> {
        property(Customer::invoiceBuyer) { if (lazyReferences) lazyResolution() }
        property(Customer::projects) { if (lazyReferences) lazyResolution() }
    }
    referenceClass<Project> {
        property(Project::defaultTask) { if (lazyReferences) lazyResolution() }
        property(Project::timesheets) { if (lazyReferences) lazyResolution() }
    }
    referenceClass<Timesheet> { property(Timesheet::baselines) { if (lazyReferences) lazyResolution() } }
    referenceClass<TimesheetBaseline> { property(TimesheetBaseline::approvals) { if (lazyReferences) lazyResolution() } }
    referenceClass<TimesheetApproval> { property(TimesheetApproval::user) { if (lazyReferences) lazyResolution() } }
    referenceClass<User> { property(User::roles) { if (lazyReferences) lazyResolution() } }
    referenceClass<MailCertificate> { property(MailCertificate::workspace) { if (lazyReferences) lazyResolution() } }
    referenceClass<InvoiceMailJob>()
    valueClass(Day::class) { property(Day::task) { if (lazyReferences) lazyResolution() } }
    valueClasses(Address::class, DayBaseline::class, InvoiceMailState::class)
    type<BinaryValue> { readAlias("net.codesup.hardgraph.timebill.model.BinaryValue", simpleCodecFormatVersion = 1u) }
}
