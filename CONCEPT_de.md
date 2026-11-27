# Architekturkonzept: JVM-native, verteilbare Objektdatenbank

**Status:** Konzept- und Anforderungsdefinition  
**Zielplattform:** Kotlin/JVM und Java  
**Mögliche Storage-Engines:** H2 MVStore, alternativ HSQLDB-nahe Ansätze, RocksDB oder andere Key-Value-Engines  
**Zweck dieses Dokuments:** Technischer Projektkontext für die Architektur, Planung und Implementierung einer neuen Objektdatenbank.

---

# 1. Projektvision

Entwickelt werden soll eine leistungsfähige, eingebettete und perspektivisch verteilbare Objektdatenbank für Kotlin- und Java-Anwendungen.

Die Datenbank soll insbesondere folgende Eigenschaften besitzen:

1. Native Unterstützung für immutable Kotlin- und Java-Objekte.
2. Globale, dauerhafte Identität persistenter Objekte, unabhängig von JVM-Instanzen und Speicherorten.
3. Identitätserhaltende Aktualisierung vollständiger Objektgraphen.
4. Kompaktes, schemaabhängiges Binärformat mit möglichst vollständig metadatenfreien Nutzdaten.
5. Trennung zwischen identitätsbehafteten Objekten und eingebetteten Werttypen.
6. Persistente, versionierte Metadaten für Java- und Kotlin-Klassenstrukturen.
7. Funktional definierte Sekundärindizes.
8. Optimistic Concurrency Control durch strukturellen Vergleich von Objektzuständen.
9. Lokales Caching, Replikation und verteilte Speicherung auf Grundlage desselben Implementierungskerns.
10. Optionales Bytecode-Enhancement zur transparenten Verwaltung von Objektidentitäten und Lazy-Referenzen.

Die Datenbank soll sich durch eine möglichst geringe Kopplung zwischen Domain-Modell und Persistenzinfrastruktur auszeichnen.

Domain-Klassen sollen grundsätzlich weder spezielle Basisklassen noch technische Interfaces oder explizite Persistenzfelder benötigen.

## 1.1 Grundprinzipien

Die Architektur trennt konsequent:

- **Logische Objektidentität:** Welches persistente Objekt wird repräsentiert?
- **Objektzustand:** Welche Werte besitzen seine Properties zu einem bestimmten Zeitpunkt?
- **Objektrevision:** Welcher persistierte Zustand beziehungsweise Commit wird referenziert?
- **Schema:** Wie werden Typen, Properties und Referenzen interpretiert?
- **Binärrepräsentation:** Wie wird der Zustand physisch gespeichert?
- **Speicherort:** Auf welchem lokalen oder entfernten Knoten liegt eine Repräsentation vor?

Diese Aspekte dürfen nicht unnötig miteinander gekoppelt werden.

Ein persistentes Objekt kann mehrere immutable JVM-Repräsentationen mit unterschiedlichen Zuständen besitzen, ohne seine globale Identität zu verlieren.

---

# 2. Historischer und technischer Hintergrund

## 2.1 Untersuchte Embedded-Datenbanken

Diskutiert wurden H2, HSQLDB, Apache Derby und SQLite.

| Datenbank | Architektur | Nebenläufige Writer | Besonderheiten |
|---|---|---|---|
| H2 | Java, MVCC, MVStore | Ja, bei konfliktfreien Änderungen | JVM-native, eigenständige Storage-Engine |
| HSQLDB | Java | Ja, abhängig vom Transaktionsmodell | Historisch mit H2 verwandt |
| Apache Derby | Java, sperrenbasiert | Ja | Projekt inzwischen eingestellt |
| SQLite | C, WAL möglich | Ein aktiver Writer | Sehr ausgereift, prozessübergreifender Dateizugriff |

H2 und HSQLDB haben gemeinsame historische Wurzeln in Hypersonic SQL.

HSQLDB entwickelte die ursprüngliche Codebasis weiter. H2 wurde später von Thomas Mueller als weitgehend neue Implementierung entwickelt.

## 2.2 Nebenläufigkeit

H2 erlaubt innerhalb einer JVM mehrere JDBC-Verbindungen mit gleichzeitig aktiven Schreibtransaktionen.

Konflikte werden insbesondere auf Zeilenebene koordiniert.

SQLite erlaubt auch im WAL-Modus grundsätzlich nur eine aktive Schreibtransaktion.

Für den geplanten Objektspeicher ist die Fähigkeit zur parallelen Verarbeitung unabhängiger Schreibtransaktionen besonders relevant.

Dabei ist zu unterscheiden zwischen:

- Parallelität fachlicher Transaktionen
- Parallelität von Änderungen an internen Datenstrukturen
- Parallelität physischer Schreiboperationen
- Skalierung des Gesamtdurchsatzes

Diese Eigenschaften sind nicht gleichbedeutend.

## 2.3 Performance

Historische Benchmarks zeigen häufig deutliche Performancevorteile von H2 gegenüber Derby und teilweise SQLite.

Die Ergebnisse sind jedoch stark abhängig von:

- JDBC-Treiber und ORM
- Transaktionsgröße
- Autocommit-Verhalten
- Commit- und Synchronisationsstrategie
- Anzahl paralleler Threads
- Indexstrukturen
- Hardware und Betriebssystem
- Datenbankversionen

Es liegt aus der bisherigen Untersuchung kein hinreichend belastbarer aktueller Benchmark vor, der H2 MVStore, HSQLDB und SQLite unter den konkret geplanten Objekt-Workloads vergleicht.

Eine eigene Benchmark-Suite ist daher vorgesehen.

---

# 3. Storage-Architektur

## 3.1 MVStore als möglicher Storage-Kern

H2 verwendet MVStore als persistente Storage-Engine.

MVStore ist unabhängig von der relationalen SQL-Schicht nutzbar und stellt unter anderem folgende Funktionen bereit:

- Persistente sortierte Maps
- Versionierte Datenstrukturen
- Copy-on-Write-basierte Speicherung
- Logstrukturierte Persistenz
- Transaktionsunterstützung über TransactionStore
- Konfigurierbare Schlüssel- und Wertserialisierung

Die direkte MVStore-API ist nicht mit einer vollständigen relationalen Transaktionsverwaltung gleichzusetzen.

Insbesondere müssen die Garantien der verwendeten Transaktions-API und ihr Verhalten bei parallelen Änderungen geprüft werden.

MVStore ist ein bevorzugter Kandidat, aber noch keine endgültig festgelegte Abhängigkeit.

## 3.2 Alternative Engines

Zu untersuchen sind insbesondere:

- H2 MVStore
- RocksDB
- MapDB
- Gegebenenfalls eine eigene In-Memory-Implementierung

Die Fachlogik soll nicht direkt von einer bestimmten Engine abhängen.

Vorgesehen ist eine schmale Storage-Abstraktion für:

- Schlüssel-Wert-Zugriff
- Sortierte Bereichsabfragen
- Atomare Transaktionen
- Konsistente Snapshots
- Persistenz und Commit
- Optionales effizientes Batch-Schreiben

Die Schnittstelle soll sich an tatsächlich benötigten Garantien orientieren und keine Fähigkeiten vortäuschen, die eine konkrete Engine nicht bereitstellt.

---

# 4. Objektmodell

## 4.1 Entities und Value Objects

Das persistente Typsystem unterscheidet zwei grundlegende Kategorien.

### Entities

Entities besitzen:

- Eine global eindeutige ObjectID
- Eine eigenständige Persistenzidentität
- Unabhängig versionierbare Zustände
- Die Möglichkeit mehrfacher Referenzierung
- Unterstützung für zyklische Referenzgraphen
- Eigenständige Replikations- und Cache-Semantik

### Value Objects

Value Objects besitzen:

- Keine eigenständige persistente Identität
- Keine unabhängig verwaltete Revision
- Eine durch ihre Werte definierte Semantik
- Inline-Serialisierung innerhalb des besitzenden Objekts

Typische Beispiele:

- Integer- und Floating-Point-Wrapper
- Boolean
- String
- UUID als Wert
- LocalDate
- LocalTime
- Instant
- Duration
- BigDecimal
- Eigene unveränderliche Wertklassen

Die Zuordnung eines Typs zur Kategorie Value Object soll definierbar sein.

Insbesondere ist nicht jede Kotlin Data Class automatisch ein Value Object.

Eine Data Class kann auch eine persistente Entity repräsentieren.

## 4.2 Referenztypen

Das Serialisierungsformat soll unterscheiden zwischen:

1. Eingebetteten Wertobjekten
2. Internen Referenzen innerhalb einer Serialisierungseinheit
3. Externen Referenzen auf persistente ObjectIDs

Interne Referenzen sollen kompakt repräsentierbar sein.

Externe Referenzen müssen unabhängig von der lokalen Speicheradresse funktionieren.

Gemeinsam referenzierte Objekte und zyklische Objektgraphen müssen korrekt abgebildet werden.

## 4.3 Immutable-first

Primär sollen immutable Objekte unterstützt werden.

Beispiel:

```kotlin
data class Address(
    val city: String,
    val street: String
)

data class Customer(
    val name: String,
    val address: Address,
    val manager: Customer?
)
```

Die Persistenzidentität eines Objekts darf nicht an seine JVM-Referenzidentität gebunden sein.

Eine neue Instanz, beispielsweise durch `copy()`, kann denselben persistenten Knoten mit einem neuen Zustand repräsentieren.

Builder können auch veränderliche JVM-Instanzen über Setter oder durch direkten Feldzugriff wiederherstellen. Jede gespeicherte Revision bleibt eine unveränderliche Momentaufnahme.

---

# 5. Globale Objektidentität

## 5.1 ObjectID

Persistente Entities erhalten eine global eindeutige Identität.

Als bevorzugte Größe werden 128 Bit betrachtet.

Mögliche Repräsentationen:

- UUIDv7
- Andere UUID-Varianten
- Eigenes 128-Bit-Format

Die konkrete Kodierung ist noch offen.

Die ObjectID ist unabhängig von:

- JVM-Instanz
- Datenbankverbindung
- Cache-Ebene
- Replikationsknoten
- Physischem Speicherort
- Aktueller Objektrevision

## 5.2 Identität und Revision

Logische Identität und Zustand sind getrennt zu verwalten.

Konzeptionell:

```text
ObjectID = 019A...7F2C

Revision R1:
    name = "Alice"

Revision R2:
    name = "Alicia"
```

Beide Revisionen repräsentieren dieselbe Entity.

Die Revision muss kein Feld des Domain-Objekts sein.

Sie kann vollständig in der Persistenzinfrastruktur verwaltet werden.

## 5.3 Unveränderte Objektzustände

Unveränderte Objekte sollen ihre vorhandene Zustands- beziehungsweise VersionID behalten.

Es ist nicht erforderlich, für jeden Commit sämtliche erreichbaren Objekte neu zu versionieren.

Die Versionierung kann über eine separate Identitäts- und Metadatenverwaltung erfolgen.

Eine mögliche Struktur:

```text
ObjectID
    └── RevisionID
          ├── SchemaVersion
          ├── ContentHash
          └── SerializedPayload
```

Eine übergeordnete Objekthistorie ordnet mehrere Revisionen derselben ObjectID zu.

Die konkrete Beziehung zwischen Commit-ID, RevisionID und ContentHash ist noch festzulegen.

Ein ContentHash kann identische Inhalte erkennen, ersetzt aber nicht automatisch die logische Objektidentität.

---

# 6. Identitätserhaltende Updates

## 6.1 Ziel

Bei einem expliziten Update eines Objektgraphen sollen die Identitäten der korrespondierenden persistenten Knoten erhalten bleiben.

Beispiel:

```kotlin
database.update(customerId) { old ->
    old.copy(
        name = "Alicia",
        address = old.address.copy(
            city = "Hamburg"
        )
    )
}
```

Falls `Customer` und `Address` beide Entities sind, sollen ihre jeweiligen ObjectIDs erhalten bleiben.

Falls `Address` als Value Object definiert ist, wird lediglich der eingebettete Wert ersetzt.

Die Datenbank muss die Unterscheidung anhand des Schemas treffen.

## 6.2 Grundproblem

Kotlin `copy()` erzeugt eine neue JVM-Instanz.

Die JVM-Referenzidentität ist daher nicht geeignet, die persistente Identität über Updates hinweg allein sicherzustellen.

Außerdem ist strukturelle Wertgleichheit kein hinreichender Identitätsnachweis.

Zwei wertgleiche Objekte können unterschiedliche Entities sein.

## 6.3 Identitätszuordnung über Identity Maps

Eine mögliche Implementierung verwendet eine transaktions- oder sessionlokale Identitätstabelle.

Beispiel:

```kotlin
class IdentityContext {
    private val identities =
        IdentityHashMap<Any, ObjectId>()

    fun bind(instance: Any, id: ObjectId) {
        identities[instance] = id
    }

    fun identityOf(instance: Any): ObjectId? =
        identities[instance]
}
```

Die Verwendung von `IdentityHashMap` ist wesentlich, da Kotlin Data Classes normalerweise wertbasierte `equals()`- und `hashCode()`-Implementierungen besitzen.

Vorteile:

- Keine Modifikation von Domain-Klassen
- Keine besonderen Interfaces
- Einfache Implementierung
- Unterstützung nicht instrumentierbarer Klassen

Nachteile:

- `copy()` überträgt die Identität nicht automatisch.
- Identitätsinformationen sind an den Context gebunden.
- Bei der Übergabe zwischen Prozessen müssen Identitäten separat übertragen werden.
- Lazy Loading erfordert weitere Mechanismen.

## 6.4 Bytecode-Enhancement

Als Alternative oder Ergänzung wird Bytecode-Enhancement betrachtet.

Persistente Klassen könnten zusätzliche technische Felder erhalten:

```kotlin
// Konzeptionelle Darstellung
internal var __objectId: ObjectId?
internal var __baseRevision: Revision?
```

Diese Felder sollen:

- Nicht zum fachlichen Datenmodell gehören
- Nicht Bestandteil der Nutzdatenserialisierung sein
- Die reguläre Kotlin-Wertsemantik möglichst nicht verändern
- Für den Anwendungsentwickler möglichst unsichtbar bleiben

Ein Enhancer könnte die generierte `copy()`-Implementierung von Kotlin Data Classes so erweitern, dass ObjectID und Basisrevision auf die neue Instanz übertragen werden.

Beispiel:

```kotlin
val updated = customer.copy(name = "Alicia")
```

`updated` wäre eine neue immutable JVM-Instanz mit derselben persistenten ObjectID.

Dabei muss berücksichtigt werden, dass zwei unabhängige Kopien desselben Ausgangsobjekts unterschiedliche konkurrierende Zustände derselben Entity darstellen können.

Die Identitätsübertragung ersetzt daher keine Konfliktkontrolle.

## 6.5 Hybridansatz

Als besonders aussichtsreich wurde eine Kombination diskutiert:

| Mechanismus | Aufgabe |
|---|---|
| Instrumentierte ObjectID | Identität über Objektkopien hinweg |
| Instrumentierte Basisrevision | Zuordnung zur ursprünglichen Version |
| Identity Map | Verwaltung geladener Instanzen |
| Expliziter Update-Kontext | Transaktions- und Änderungsgrenzen |
| Schema Registry | Persistente Typ- und Layoutinformationen |

Der Objektkern soll möglichst auch ohne Enhancement funktionsfähig sein.

Enhancement wäre eine optionale Komfort- und Optimierungsschicht.

## 6.6 Kopieren versus Neuanlegen

Noch zu entscheiden ist die Semantik von `copy()`.

Diskutierter Vorschlag:

- `copy()` erhält standardmäßig die persistente Identität.
- Eine explizite Operation erzeugt aus einer Kopie eine neue Entity.

Beispielsweise:

```kotlin
val sameEntity = customer.copy(name = "Alicia")

val newEntity = database.asNewEntity(
    customer.copy(name = "Bob")
)
```

Die API ist lediglich ein Vorschlag.

---

# 7. Serialisierungsformat

## 7.1 Grundanforderungen

Entwickelt werden soll ein eigenes Binärformat mit:

- Expliziter Nullability
- Optimierung finaler Typen
- Polymorpher Typunterstützung
- Eingebetteten Werttypen
- Internen und externen Referenzen
- Signed und unsigned Integer-Typen
- Verschiedenen Integer-Breiten
- Floating-Point-Typen
- Verschiedenen String-Kodierungen
- Erweiterbaren benutzerdefinierten Typen

Vorgesehene String-Kodierungen:

- UTF-8
- UTF-16
- UTF-32

Die Auswahl soll möglichst über das Schema erfolgen, sodass keine redundanten Kodierungsinformationen in jedem einzelnen Wert erforderlich sind.

## 7.2 Metadatenfreie Nutzdaten

Property-Namen, Klassennamen und sonstige wiederholte Typinformationen sollen nicht in jedem serialisierten Objekt gespeichert werden.

Stattdessen wird das Binärlayout über eine externe Schema Registry definiert.

Beispiel:

```kotlin
data class Customer(
    val name: String,
    val age: UInt,
    val manager: Customer?
)
```

Mögliche physische Repräsentation:

```text
Null-Bitmap
UTF-8-Length + UTF-8-Bytes
Unsigned-VarInt
External-ObjectID (falls nicht null)
```

Die Schema-Version wird über separate Metadaten der gespeicherten Objektrevision zugeordnet.

## 7.3 Typoptimierungen

### Finale Typen

Bei statisch bekannten finalen Typen muss keine dynamische Typkennung gespeichert werden.

### Polymorphe Typen

Bei polymorphen Properties wird eine kompakte Kennung des konkreten Typs benötigt.

### Werttypen

Werttypen werden inline und ohne eigene ObjectID serialisiert.

### Referenztypen

Identitätsbehaftete Objekte werden über Referenzen oder definierte interne Knotentabellen repräsentiert.

## 7.4 Kanonische Repräsentation

Eine deterministische, möglichst kanonische Serialisierung ist wünschenswert.

Ziel:

Gleiche logische Zustände unter derselben Schemaversion erzeugen identische Binärrepräsentationen.

Dazu müssen unter anderem festgelegt werden:

- Reihenfolge von Properties
- Reihenfolge ungeordneter Collections
- String-Normalisierung
- Floating-Point-Sonderwerte
- NaN-Repräsentationen
- Null-Kodierung
- Referenzkodierung
- Umgang mit polymorphen Typen

Kanonische Serialisierung kann ContentHashing, Deduplizierung und Replikation vereinfachen.

Sie ist jedoch kein Ersatz für die explizite Verwaltung von Objektidentitäten.

---

# 8. Schema Registry und Metamodell

## 8.1 Grundidee

Die Datenbank besitzt ein eigenes, persistentes und versioniertes Metamodell.

Dieses soll insbesondere auf Kotlin- und Java-Klassenstrukturen zugeschnitten sein.

Es ist unabhängig von der aktuellen Laufzeitrepräsentation der Klassen.

## 8.2 Typdefinitionen

Konzeptionell:

```text
TypeDefinition
    typeId
    logicalName
    typeVersion
    superclass
    properties[]
    serializationLayout
```

Property-Definition:

```text
PropertyDefinition
    propertyId
    name
    type
    nullable
    embedded
    defaultValue
```

Weitere Informationen können beispielsweise umfassen:

- Finalität
- Polymorphie
- Generische Typinformationen
- Collection-Typen
- Mutability
- Referenzsemantik
- Konstruktorinformationen
- Kotlin-spezifische Nullability
- Value-Class-Eigenschaften

## 8.3 Stabile Property-IDs

Properties sollen möglichst über stabile Identitäten verfügen.

Dadurch werden Änderungen am Klassenmodell unterstützt:

- Umbenennung
- Hinzufügen
- Entfernen
- Änderung des Typs
- Änderung der Serialisierung
- Migration zwischen eingebetteten und referenzierten Objekten

Eine reine Umbenennung muss nicht zwangsläufig das Binärlayout verändern.

## 8.4 Logisches und physisches Schema

Es soll zwischen zwei Ebenen unterschieden werden:

1. Logische Schemaversion
2. Physische Layoutversion

Diese können unabhängig voneinander weiterentwickelt werden.

Alte Objektversionen müssen auch dann interpretierbar bleiben, wenn die aktuellen Kotlin-/Java-Klassen inzwischen verändert wurden.

Mögliche Strategien:

- Lazy Migration beim Lesen
- Migration beim nächsten Update
- Explizite Hintergrundmigration
- Dauerhafte Unterstützung älterer Layouts

---

# 9. Funktionale Sekundärindizes

## 9.1 Grundidee

Sekundärindizes sollen nicht ausschließlich auf deklarativen Property-Pfaden beruhen.

Stattdessen werden sie durch Funktionen definiert, die aus einem Objekt einen oder mehrere Indexschlüssel berechnen.

Beispiel:

```kotlin
index<Customer, String>("customer-name") {
    it.name.lowercase()
}
```

Zusammengesetzter Schlüssel:

```kotlin
index<Customer, Pair<String, UInt>>("customer-key") {
    it.name.lowercase() to it.age
}
```

Damit werden unterstützt:

- Berechnete Schlüssel
- Normalisierte Strings
- Zusammengesetzte Schlüssel
- Verschachtelte Properties
- Benutzerdefinierte Indexlogik

## 9.2 Persistenz von Indexfunktionen

Indexfunktionen sollen dauerhaft im System speicherbar sein.

Diskutierte Ansätze:

### Serialisierte JVM-Lambdas

Technisch teilweise möglich, aber problematisch hinsichtlich:

- Compilerabhängigkeit
- Klassenkompatibilität
- Versionssicherheit
- Abhängigkeiten
- Sicherheit
- Determinismus

Eine Java-serialisierbare Lambda ist daher nicht automatisch ein geeignetes dauerhaftes Datenbankformat.

### Versionierte JVM-Codeartefakte

Funktionen könnten als JVM-Bytecode zusammen mit Metadaten gespeichert werden.

Erforderlich wären insbesondere:

- Eindeutige Funktionsidentität
- Versionskennung
- Code-Hash
- Definierte Abhängigkeiten
- Kontrollierte Ausführung

### Persistenter Ausdrucksbaum

Alternative Darstellung:

```text
lowercase(
    property(Customer, "name")
)
```

Vorteile:

- Portabilität
- Validierbarkeit
- Einfachere Versionierung
- Möglichkeit zur Optimierung und Kompilierung

## 9.3 Anforderungen an Indexfunktionen

Indexfunktionen sollten möglichst:

- Deterministisch
- Nebenwirkungsfrei
- Reproduzierbar
- Versionsstabil
- Kontrolliert ausführbar

sein.

Die Ergebnisse dürfen nicht unkontrolliert von Uhrzeit, Zufallszahlen, externen Diensten oder veränderlichem globalem Zustand abhängen.

## 9.4 Indexversionierung

Ändert sich die Indexfunktion, entsteht eine neue Indexdefinition oder Indexversion.

Bestehende Indexdaten müssen gegebenenfalls neu aufgebaut werden.

Der Aufbau eines neuen Index sollte nach Möglichkeit parallel zum laufenden Betrieb erfolgen können.

## 9.5 Atomare Indexaktualisierung

Änderungen an Objekten und den davon betroffenen Sekundärindizes müssen konsistent veröffentlicht werden.

Insbesondere dürfen keine dauerhaft sichtbaren Zwischenzustände entstehen, in denen der Objektzustand und seine Indizes unterschiedliche Revisionen repräsentieren.

---

# 10. Optimistic Concurrency Control

## 10.1 Grundidee

Die Datenbank soll Optimistic Concurrency ohne explizite Versionsfelder in Domain-Klassen unterstützen.

Änderungen werden durch Vergleich der Properties erkannt.

Dabei werden drei Zustände betrachtet:

1. Ursprünglich gelesener Zustand
2. Lokal erzeugter neuer Zustand
3. Aktuell persistierter Zustand

**Zurückgestellt bis zur Änderungserkennung außerhalb des Stores.** Anwendungscode kann eine veränderliche JVM-Instanz nach dem Lesen direkt bearbeiten. Ein erneuter Lesezugriff in derselben Session kann dieselbe, inzwischen geänderte Instanz liefern. Als Vergleichsbasis dient deshalb die ursprünglich gelesene Revision. Bei der Implementierung der Änderungserkennung ist zu klären, wie der bearbeitete Objektgraph mit dieser Revision verglichen wird und welche Knoten eine neue Revision in ihrer jeweiligen Objekthistorie benötigen.

## 10.2 Objektbezogene Konflikte

Eine einfache Strategie betrachtet jede konkurrierende Änderung derselben Entity als Konflikt.

Diese Strategie ist robust und vergleichsweise leicht zu implementieren.

## 10.3 Property-bezogene Konflikte

Eine weitergehende Strategie erlaubt das Zusammenführen unabhängiger Änderungen.

Beispiel:

```text
Original:
    name = "Alice"
    age  = 30

Transaktion A:
    name = "Alicia"
    age  = 30

Transaktion B:
    name = "Alice"
    age  = 31
```

Beide Änderungen betreffen unterschiedliche Properties.

Ein Drei-Wege-Vergleich könnte sie zu folgendem Zustand zusammenführen:

```text
name = "Alicia"
age  = 31
```

Dies soll nicht automatisch bedeuten, dass jede Kombination disjunkter Änderungen fachlich zulässig ist.

Invarianten über mehrere Properties oder Objekte müssen gesondert berücksichtigt werden.

## 10.4 ABA-Problem

Ein vollständiger Wertevergleich erkennt nicht zwangsläufig, dass ein Objekt zwischenzeitlich geändert und wieder auf seinen ursprünglichen Wert zurückgesetzt wurde.

Falls solche Änderungen relevant sind, muss eine interne Revision oder ein Commit-Nachweis berücksichtigt werden.

Dazu sind keine expliziten Versionsfelder im Domain-Modell erforderlich.

## 10.5 Atomare Validierung

Konfliktprüfung und Commit müssen atomar koordiniert werden.

Andernfalls könnten zwei Transaktionen denselben Ausgangszustand prüfen und anschließend gegenseitig Änderungen überschreiben.

Die konkrete Strategie hängt von den Transaktionsgarantien des Storage-Backends ab.

---

# 11. ChangeSets

## 11.1 Grundidee

Änderungen sollen durch ein explizites, maschinenlesbares ChangeSet repräsentiert werden.

Konzeptionell:

```kotlin
data class ObjectChange(
    val objectId: ObjectId,
    val baseRevision: Revision,
    val changes: List<PropertyChange>
)

data class PropertyChange(
    val propertyId: PropertyId,
    val oldValue: Value,
    val newValue: Value
)
```

Dies ist ein logisches Modell, keine Vorgabe für das physische Serialisierungsformat.

## 11.2 Aufgaben von ChangeSets

ChangeSets können verwendet werden für:

- Optimistic Concurrency
- Drei-Wege-Merges
- Sekundärindex-Aktualisierung
- Replikation
- Cache-Aktualisierung
- Auditierung
- Rekonstruktion historischer Änderungen

## 11.3 Vollständige Zustände und Änderungen

ChangeSets sollen nicht zwangsläufig die einzige persistierte Repräsentation bilden.

Der aktuelle vollständige Zustand eines Objekts muss effizient abrufbar sein.

Eine mögliche Architektur kombiniert:

- Vollständige Objektzustände
- Versionierte Objektmetadaten
- Ein transaktionales Commit-Log
- Inkrementelle ChangeSets

Die konkrete Retention historischer Zustände und ChangeSets ist noch offen.

## 11.4 Commit-Identität

Jede bestätigte Änderung beziehungsweise Transaktion sollte eine eindeutige Identität erhalten.

Dadurch können Replikationsereignisse mehrfach übertragen werden, ohne mehrfach angewendet zu werden.

Für eine zuverlässige Replikation müssen außerdem Reihenfolge, Abhängigkeiten und Basisrevisionen berücksichtigt werden.

---

# 12. Bytecode-Enhancement

## 12.1 Ziele

Bytecode-Enhancement soll Domain-Klassen um technische Persistenzfunktionen erweitern können, ohne deren Quellcode verändern zu müssen.

Mögliche Funktionen:

- ObjectID-Feld
- Basisrevision
- Identitätserhaltende `copy()`-Operationen
- Lazy Loading
- Optimierte Property-Zugriffe
- Unterstützung des Serializers

## 12.2 Implementierungsoptionen

### Build-Time-Enhancement

Nach dem Kotlin-/Java-Compiler werden Class-Dateien transformiert.

Mögliche Bibliotheken:

- ASM
- Byte Buddy

Vorteile:

- Transformation vor der Klassennutzung
- Kein Laufzeit-Agent erforderlich
- Gute Kontrollierbarkeit der erzeugten Klassen

### Java-Agent

Transformation beim Klassenladen.

Vorteile:

- Keine zwingende Änderung des Build-Prozesses
- Unterstützung zur Laufzeit geladener Klassen

Einschränkungen:

- Instrumentierung muss rechtzeitig erfolgen.
- Nachträgliche Retransformation erlaubt nicht beliebige strukturelle Klassenänderungen.
- Classloader und JVM-Modulsystem müssen berücksichtigt werden.

### Kotlin-Compiler-Plugin

Könnte Kotlin-spezifische Semantik besonders gut berücksichtigen.

Nachteile:

- Stärkere Kopplung an Kotlin-Compiler-Versionen
- Keine automatische Abdeckung beliebiger Java-Klassen

## 12.3 Kotlin Data Classes

Besonders zu untersuchen sind:

- `copy()`
- `copy$default()`
- `componentN()`
- `equals()`
- `hashCode()`
- `toString()`
- Primärkonstruktoren
- Finale Backing Fields
- Generierte Getter
- Direkte Feldzugriffe

Ein zusätzliches ObjectID-Feld wird von Kotlin nicht automatisch durch `copy()` übernommen.

Eine entsprechende Semantik müsste gezielt implementiert werden.

## 12.4 Semantische Kompatibilität

Die reguläre Kotlin-Wertsemantik soll möglichst erhalten bleiben.

Insbesondere sollen technische Identitätsfelder nicht automatisch Bestandteil von `equals()` oder `hashCode()` werden.

Die persistente Identität wird durch die Datenbank verwaltet, nicht durch die fachliche Gleichheitsdefinition der Domain-Klasse.

---

# 13. Lazy Loading

## 13.1 Ziel

Referenzen auf persistente Objekte sollen bei Bedarf verzögert aufgelöst werden können.

Das Domain-Modell soll dafür möglichst keine speziellen Wrapper-Typen verwenden müssen.

Beispiel:

```kotlin
data class Customer(
    val name: String,
    val manager: Customer?
)
```

`manager` könnte eine verzögert geladene persistente Referenz darstellen.

## 13.2 Technische Schwierigkeiten

Kotlin-Klassen sind standardmäßig final.

Auch Data Classes besitzen normalerweise finale Properties und Getter.

Klassische Proxy-Subklassen sind daher nur eingeschränkt geeignet.

Bytecode-Enhancement könnte Property-Zugriffe direkt instrumentieren.

Zu beachten sind:

- Finale Felder
- Konstruktorinitialisierung
- Direkte Feldzugriffe
- Kotlin-generierte Methoden
- Reflection
- Serialisierung
- `equals()` und `hashCode()`
- `toString()`
- `copy()`

Insbesondere darf ein nicht initialisierter Lazy-Wert nicht einfach durch `null` repräsentiert werden, wenn das deklarierte Kotlin-Property nicht nullable ist.

## 13.3 Transparenz und I/O

Ein scheinbar einfacher Property-Zugriff könnte durch Lazy Loading Datenbank- oder Netzwerk-I/O auslösen.

Das kann erhebliche Auswirkungen auf Latenz, Fehlerverhalten und Threading haben.

Deshalb soll Lazy Loading zwar technisch transparent möglich sein, aber hinsichtlich seines Laufzeitverhaltens explizit kontrollierbar bleiben.

Offen sind insbesondere:

- Lazy Loading bei geschlossener Session
- Verhalten bei Netzwerkfehlern
- Unterstützung asynchroner Zugriffe
- Lazy Loading innerhalb von `equals()` oder `toString()`
- Prefetching
- Batch-Auflösung von Referenzen

---

# 14. Verteilte Architektur

## 14.1 Ziel

Die Datenbank soll perspektivisch über mehrere Prozesse und Rechner verteilt betrieben werden können.

Die globale ObjectID ermöglicht es, dieselbe Entity unabhängig von ihrem Speicherort zu referenzieren.

## 14.2 Einheitlicher Kern

Primärdatenbank, Replik, persistenter Cache und In-Memory-Cache sollen möglichst dieselbe Kernimplementierung verwenden.

Unterschiede ergeben sich hauptsächlich aus:

- Autorität über Änderungen
- Persistenzkonfiguration
- Datenumfang
- Replikationsstrategie
- Cache-Eviction
- Synchronisationsverhalten

## 14.3 Mögliche Knotenrollen

| Rolle | Funktion |
|---|---|
| Primary | Autoritativer Zustand und Commit-Log |
| Replica | Vollständige oder partielle Replik |
| Persistent Cache | Lokaler dauerhafter Cache |
| Memory Cache | Flüchtiger Cache |
| Offline Node | Lokale Arbeit mit späterer Synchronisation |

## 14.4 Mehrstufige Caches

Eine mögliche Topologie:

```text
Primary Database
        |
        v
Regional Replica
        |
        +----------------+
        |                |
        v                v
Application Cache A  Application Cache B
        |
        v
Session Cache
```

Änderungen sollen über mehrere Ebenen propagiert werden können.

Dabei soll die Objektidentität unverändert bleiben.

## 14.5 Replikationsmodell

Ein transaktionales Änderungslog könnte die Grundlage der Replikation bilden.

Replikationsereignisse enthalten konzeptionell:

- Commit-ID
- ObjectID
- Basisrevision
- Neue Revision
- ChangeSet oder vollständigen Zustand
- Gegebenenfalls Schema- und Indexversionen

Die Anwendung muss idempotent erfolgen können.

## 14.6 Konsistenz

Zunächst erscheint ein Single-Writer- beziehungsweise Single-Authority-Modell pro Objekt oder Shard am einfachsten.

Dabei darf nur der autoritative Knoten Änderungen verbindlich bestätigen.

Replikate und Caches können asynchron aktualisiert werden.

Multi-Writer-Replikation wäre eine spätere Erweiterung.

Sie erfordert zusätzliche Mechanismen für:

- Konflikterkennung
- Merge-Strategien
- Kausale Abhängigkeiten
- Transaktionsgrenzen
- Gegebenenfalls Konsensprotokolle

Globale ObjectIDs allein gewährleisten keine verteilte Konsistenz.

## 14.7 Objektübertragung zwischen JVM-Prozessen

Bei Verwendung einer externen Identity Map muss die ObjectID parallel zur Objektrepräsentation übertragen werden.

Bei instrumentierten Klassen kann die ObjectID in technischen Feldern verfügbar sein.

Das Netzwerkprotokoll muss die Identität jedoch unabhängig davon explizit und eindeutig transportieren können.

Die Persistenzsemantik darf nicht voraussetzen, dass auf allen Knoten dieselben instrumentierten JVM-Klassen vorhanden sind.

---

# 15. Content Hashing und Versionierung

Ein früher diskutierter Ansatz sieht vor, Objektversionen zusätzlich durch ContentHashes zu identifizieren.

Für 128-Bit-Kennungen könnte beispielsweise ein auf 128 Bit gekürzter kryptografischer Hash verwendet werden.

Zu unterscheiden sind:

- Zufällig oder zeitbasiert erzeugte ObjectIDs
- Inhaltlich bestimmte ContentHashes
- Revisionskennungen
- Commit-IDs

Ein ContentHash kann effizient erkennen, ob sich der kanonisch serialisierte Zustand geändert hat.

Bei sicherheitsrelevanter oder dauerhaft kollisionskritischer Nutzung müssen Hashalgorithmus, Hashlänge und Kollisionsstrategie sorgfältig festgelegt werden.

Für eine starke Kollisionsresistenz ist ein 256-Bit-Hash gegebenenfalls vorzuziehen.

Unveränderte Objekte sollen ihre vorhandene VersionID behalten.

Bei geänderten Objekten wird eine neue Revision erzeugt.

Die Zuordnung mehrerer Revisionen zu einer logischen Objekthistorie erfolgt über separate Metadaten.

---

# 16. Transaktionsarchitektur

Die Datenbank benötigt eine eigenständige Transaktionsschicht oberhalb der Storage-Engine.

Ihre Aufgaben umfassen:

1. Verwaltung geladener Objektzustände
2. Verwaltung von ObjectIDs
3. Identitätserhaltende Updates
4. Erkennung struktureller Änderungen
5. Konfliktprüfung
6. Optionales Property-Merging
7. Aktualisierung von Sekundärindizes
8. Erzeugung von ChangeSets
9. Atomaren Commit
10. Veröffentlichung von Replikationsereignissen

Die atomare Einheit sollte nicht zwangsläufig ein einzelnes Objekt sein.

Eine Transaktion kann Änderungen an mehreren Entities enthalten.

Insbesondere müssen objektübergreifende Invarianten berücksichtigt werden.

Ein Property-basierter Merge allein gewährleistet keine vollständige Serialisierbarkeit.

---

# 17. Vorgeschlagene Modulstruktur

Die folgende Struktur ist ein Architekturvorschlag, keine bereits getroffene Implementierungsentscheidung. Die aktuellen Gradle-Module sind in der [Modulübersicht](README.md#modules) aufgeführt.

```text
objectdb/
├── objectdb-core/
│   ├── ObjectId
│   ├── Revision
│   ├── IdentityContext
│   └── ObjectModel
│
├── objectdb-schema/
│   ├── TypeDefinition
│   ├── PropertyDefinition
│   ├── SchemaRegistry
│   └── SchemaMigration
│
├── objectdb-serialization/
│   ├── BinaryEncoder
│   ├── BinaryDecoder
│   ├── ValueTypeCodec
│   └── ReferenceCodec
│
├── objectdb-storage-api/
│   ├── KeyValueStore
│   ├── StorageTransaction
│   └── StorageSnapshot
│
├── objectdb-storage-mvstore/
│   └── MVStoreBackend
│
├── objectdb-transactions/
│   ├── ObjectTransaction
│   ├── ChangeSet
│   ├── ConflictDetector
│   └── MergeEngine
│
├── objectdb-index/
│   ├── IndexDefinition
│   ├── IndexFunction
│   ├── IndexStore
│   └── IndexBuilder
│
├── objectdb-enhancer/
│   ├── ClassEnhancer
│   ├── IdentityEnhancer
│   └── LazyReferenceEnhancer
│
├── objectdb-replication/
│   ├── CommitLog
│   ├── ReplicationProtocol
│   └── ReplicationManager
│
├── objectdb-cache/
│   ├── ObjectCache
│   ├── CachePolicy
│   └── CacheSynchronization
│
└── objectdb-benchmarks/
    ├── SerializationBenchmarks
    ├── StorageBenchmarks
    ├── TransactionBenchmarks
    └── ConcurrencyBenchmarks
```

Die Module sollen nur dann tatsächlich getrennt werden, wenn dies durch klare Abhängigkeiten und eigenständige Verantwortlichkeiten gerechtfertigt ist.

---

# 18. Benchmark-Strategie

Eine eigene Benchmark-Suite soll insbesondere folgende Szenarien untersuchen:

## 18.1 Storage

- Zufällige Key-Lookups
- Sequenzielle Scans
- Einzelne Inserts
- Batch-Inserts
- Updates
- Deletes
- Unterschiedliche Payload-Größen

## 18.2 Nebenläufigkeit

Messungen mit beispielsweise:

```text
1, 2, 4, 8, 16, 32 Threads
```

Szenarien:

- Read-only
- Write-only
- Gemischte Lese-/Schreiblast
- Schreibzugriffe auf unabhängige Objekte
- Schreibkonflikte auf denselben Objekten
- Lange Lesetransaktionen
- Lange Schreibtransaktionen

## 18.3 Transaktionen

Unterschiedliche Transaktionsgrößen:

```text
1, 10, 100, 1000 Operationen
```

Zu messen:

- Transaktionen pro Sekunde
- Operationen pro Sekunde
- p50-Latenz
- p95-Latenz
- p99-Latenz
- Lock-Wartezeiten
- Konflikte
- Retries
- Speicherverbrauch
- GC-Overhead

## 18.4 Serialisierung

Vergleiche mit etablierten Serialisierungsverfahren können hilfreich sein, beispielsweise:

- Java Serialization
- Kotlinx Serialization
- CBOR
- Protocol Buffers

Die Vergleichbarkeit hängt davon ab, welche Features und Schemaannahmen jeweils genutzt werden.

## 18.5 Methodik

Benchmarks sollen:

- Aktuelle Versionen verwenden
- JVM-Warmup berücksichtigen
- Wiederholt durchgeführt werden
- Persistenzgarantien vergleichbar konfigurieren
- Heap- und Cache-Größen dokumentieren
- Kalt- und Warm-Cache unterscheiden
- Reproduzierbar sein

---

# 19. Wesentliche Architektur-Risiken

## 19.1 Identitätszuordnung

Strukturelle Gleichheit genügt nicht, um persistente Objektidentität zuverlässig zu rekonstruieren.

Besonders kritisch sind:

- Listen mit verschobenen Elementen
- Duplizierte Werte
- Mehrfachreferenzen
- Zyklische Graphen
- Gleichzeitige unabhängige Kopien

Es muss einen eindeutigen Mechanismus zur Identitätsübertragung geben.

## 19.2 Bytecode-Enhancement

Risiken entstehen durch:

- Kotlin-Compiler-Versionen
- JVM-Verifikation
- Generierte Methoden
- Finale Felder
- Reflection
- Classloader
- Java-Modulsystem
- Instrumentierung fremder Bibliotheken

Der Kern sollte ohne Enhancement testbar bleiben.

## 19.3 Lazy Loading

Transparente Netzwerkzugriffe durch Property-Getter können zu schwer nachvollziehbaren Laufzeitkosten führen.

Lazy Loading muss deshalb kontrollierbar und beobachtbar sein.

## 19.4 Schemaentwicklung

Alte Daten müssen auch nach Änderungen des Klassenmodells interpretierbar bleiben.

Eine Abhängigkeit von aktuellen JVM-Klassennamen oder serialisierten Lambda-Implementierungen wäre langfristig problematisch.

## 19.5 Verteilte Konsistenz

Mehrstufige Caches und asynchrone Replikation erfordern klare Garantien.

Insbesondere muss festgelegt werden, wann ein Schreibvorgang als erfolgreich gilt und welche Zustände ein Leser sehen darf.

## 19.6 Persistierte ausführbare Funktionen

Indexfunktionen müssen hinsichtlich Versionierung, Sicherheit, Determinismus und Abhängigkeiten kontrolliert werden.

Unkontrollierte Ausführung beliebigen JVM-Bytecodes wäre für ein allgemeines Datenbanksystem problematisch.

---

# 20. Vorgeschlagene Entwicklungsphasen

## Phase 1: Minimaler lokaler Objektkern

Ziel:

Ein funktionierender lokaler Objektspeicher mit expliziter Transaktions-API.

Umfang:

- ObjectID
- Schema Registry
- Binärserialisierung
- Entities und Value Objects
- Persistenz über MVStore
- Identity Map
- Explizite Updates
- Einfache Revisionen

Noch nicht erforderlich:

- Bytecode-Enhancement
- Verteilte Replikation
- Persistierter JVM-Code
- Transparente Lazy-Referenzen

## Phase 2: Identitätserhaltende Graphupdates

Ziel:

Korrekte Verwaltung immutable Objektgraphen.

Umfang:

- Identitätszuordnung
- Struktureller Vergleich
- Behandlung von Collections
- Gemeinsame Referenzen
- Zyklische Graphen
- ChangeSets
- Optimistic Concurrency

## Phase 3: Funktionale Sekundärindizes

Ziel:

Berechnete und dauerhaft verwaltete Indizes.

Umfang:

- Indexdefinitionen
- Versionierte Funktionen
- Indexspeicherung
- Atomare Indexupdates
- Index-Rebuild
- Abfrage-API

## Phase 4: Bytecode-Enhancement

Ziel:

Transparente technische Identitätsverwaltung.

Umfang:

- ObjectID-Felder
- Basisrevision
- Instrumentierte `copy()`-Methoden
- Build-Time-Enhancement
- Tests für Kotlin- und Java-Klassen

Lazy Loading sollte separat entwickelt und getestet werden.

## Phase 5: Replikation und Caching

Ziel:

Mehrere Instanzen desselben Objektkerns synchronisieren.

Umfang:

- Commit-Log
- Replikationsprotokoll
- Vollständige und partielle Replikate
- Persistente Caches
- In-Memory-Caches
- Mehrstufige Propagation
- Recovery nach Verbindungsunterbrechungen

## Phase 6: Erweiterte Verteilung

Mögliche spätere Funktionen:

- Offline-Änderungen
- Multi-Writer-Replikation
- Konfliktauflösung über Knoten hinweg
- Sharding
- Verteilte Transaktionen
- Erweiterte Konsistenzmodelle

---

# 21. Noch offene Grundsatzentscheidungen

Vor der Implementierung sollten insbesondere folgende Fragen geklärt werden.

### Identität

1. Welches konkrete 128-Bit-ObjectID-Format wird verwendet?
2. Übernimmt `copy()` immer die ObjectID?
3. Wie wird explizit eine neue Entity aus einer Kopie erzeugt?
4. Wie werden Identitäten bei Collections und Graphtransformationen erhalten?

### Serialisierung

5. Wie wird das binäre Schema konkret kodiert?
6. Wie werden polymorphe Typen repräsentiert?
7. Welche String-Kodierung ist der Default?
8. Wie werden Collections und Maps kanonisch serialisiert?
9. Wie werden interne Referenzen und Zyklen abgebildet?

### Schema

10. Wie werden stabile TypeIDs und PropertyIDs vergeben?
11. Wie werden Klassenänderungen erkannt?
12. Welche Migrationsmechanismen sind vorgesehen?

### Transaktionen

13. Welche Isolation wird garantiert?
14. Wann sind automatische Property-Merges zulässig?
15. Wie werden objektübergreifende Invarianten geschützt?
16. Wie werden ContentHash, RevisionID und Commit-ID voneinander abgegrenzt?

### Indizes

17. Werden Indexfunktionen als JVM-Code, Ausdrucksbäume oder beides gespeichert?
18. Wie wird die Ausführung kontrolliert?
19. Wie werden Indexversionen migriert?

### Enhancement

20. Build-Time-Enhancement, Java-Agent oder Compiler-Plugin?
21. Wie werden Kotlin-generierte Methoden behandelt?
22. Wie wird Lazy Loading für finale Properties umgesetzt?

### Verteilung

23. Welche Autoritätsstruktur wird verwendet?
24. Welche Konsistenzgarantien besitzen Caches?
25. Wie erfolgt die Propagation über mehrere Ebenen?
26. Welche Offline- und Multi-Writer-Funktionen werden benötigt?

---

# 22. Hinweise für Codex

Dieses Dokument beschreibt ein Architekturziel und die bisher diskutierten technischen Ansätze.

Es ist **keine vollständige, bereits validierte Implementierungsspezifikation**.

Bei der weiteren Entwicklung gelten folgende Leitlinien:

1. Zwischen verbindlichen Anforderungen und vorgeschlagenen Lösungen unterscheiden.
2. Noch offene Architekturfragen nicht stillschweigend als entschieden behandeln.
3. Den Storage-Kern unabhängig von der konkreten Engine entwerfen.
4. Die Identität persistenter Objekte strikt von JVM-Referenzidentität und Wertgleichheit trennen.
5. Immutable Objekte als primäres Programmiermodell behandeln.
6. Die Trennung zwischen Entities und Value Objects konsequent durchsetzen.
7. Schema und Nutzdaten getrennt verwalten.
8. Transaktionsgarantien explizit spezifizieren und testen.
9. Bytecode-Enhancement zunächst als optionale Schicht betrachten.
10. Replikation auf Grundlage eines eindeutig definierten Commit- und Änderungsmodells entwickeln.
11. Performanceannahmen durch reproduzierbare Benchmarks überprüfen.
12. Bei Architekturentscheidungen zuerst Alternativen, Vor- und Nachteile sowie Auswirkungen auf spätere Erweiterungen darstellen.

## Empfohlener erster Arbeitsschritt

Vor der eigentlichen Implementierung sollte eine technische Spezifikation des minimalen Objektkerns erstellt werden.

Sie sollte mindestens enthalten:

- Definition von ObjectID, RevisionID und ContentHash
- Minimales Schema-Metamodell
- Abgrenzung von Entity und Value Object
- Binärformat für primitive Werte und Referenzen
- Identity-Map-Konzept
- Update- und Transaktionssemantik
- Minimale Storage-Schnittstelle
- Persistenzprototyp auf Basis von MVStore
- Testfälle für Identitätserhaltung und konkurrierende Updates

Ziel ist zunächst ein kleiner, nachweislich korrekter und benchmarkfähiger Prototyp.

Die spätere verteilte Architektur soll bereits bei der Definition von Identitäten, Revisionen und Transaktionsereignissen berücksichtigt werden, ohne ihre vollständige Implementierung in der ersten Entwicklungsphase vorauszusetzen.
