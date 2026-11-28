/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.timebill.model.*
import com.kscs.timebill.model.InvoiceMailState
import java.net.URI

/** Opens the Timebill model with constructor-built entities and inline JPA value types. */
fun ByteStore.timebillStore(configure: ClassRegistryBuilder.() -> Unit = {}): ObjectStore =
    timebillStore(SchemaPublicationMode.Automatic, configure)

fun ByteStore.timebillStore(publicationMode: SchemaPublicationMode, configure: ClassRegistryBuilder.() -> Unit = {}): ObjectStore = objectStore(publicationMode) {
    registerTimebillModel()
    configure()
}

/** Registers the immutable Timebill entities, inline values and their codecs. */
fun ClassRegistryBuilder.registerTimebillModel() {
    simpleValueClasses {
        codec<URI>({ putString(it.toString()) }, { URI(getString()) })
        codec<BinaryValue>({ putByteArray(it.bytes()) }, { BinaryValue(getByteArray()) })
    }
    valueClasses(Address::class, Day::class, DayBaseline::class, InvoiceMailState::class)
    referenceClass<Customer> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<InvoiceBuyer> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<InvoiceMailJob> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<InvoiceSeller> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<MailCertificate> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<Project> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<Role> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<Task> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<TimesheetApproval> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<TimesheetBaseline> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<Timesheet> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<User> { identityManager(IdentifiableIdentityManager()) }
    referenceClass<Workspace> { identityManager(IdentifiableIdentityManager()) }
}
