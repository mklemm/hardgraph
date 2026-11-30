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
        property(Workspace::invoiceSeller) { lazyResolution(lazyReferences) }
        property(Workspace::customers) { lazyResolution(lazyReferences) }
        property(Workspace::tasks) { lazyResolution(lazyReferences) }
        property(Workspace::users) { lazyResolution(lazyReferences) }
    }
    referenceClass<Customer> {
        property(Customer::invoiceBuyer) { lazyResolution(lazyReferences) }
        property(Customer::projects) { lazyResolution(lazyReferences) }
    }
    referenceClass<Project> {
        property(Project::defaultTask) { lazyResolution(lazyReferences) }
        property(Project::timesheets) { lazyResolution(lazyReferences) }
    }
    referenceClass<Timesheet> { property(Timesheet::baselines) { lazyResolution(lazyReferences) } }
    referenceClass<TimesheetBaseline> { property(TimesheetBaseline::approvals) { lazyResolution(lazyReferences) } }
    referenceClass<TimesheetApproval> { property(TimesheetApproval::user) { lazyResolution(lazyReferences) } }
    referenceClass<User> { property(User::roles) { lazyResolution(lazyReferences) } }
    referenceClass<MailCertificate> { property(MailCertificate::workspace) { lazyResolution(lazyReferences) } }
    referenceClass<InvoiceMailJob>()
    valueClass(Day::class) { property(Day::task) { lazyResolution(lazyReferences) } }
    valueClasses(Address::class, DayBaseline::class, InvoiceMailState::class)
    type<BinaryValue> { readAlias("net.codesup.hardgraph.timebill.model.BinaryValue", simpleCodecFormatVersion = 1u) }
}
