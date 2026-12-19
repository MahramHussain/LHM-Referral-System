# UC-01 typed model dictionary

These signatures describe the model used by [uc01.ocl](uc01.ocl). Figure numbers refer to the design diagrams in the report appendix.

## Values and observation boundaries

- A scalar is required once unless marked `[0..1]`. An absent optional scalar has no value. Guard it before dereferencing, comparing amounts or reading times. Absence differs from an invalid evaluation, empty text, zero, an empty collection and the defined outcome UNKNOWN. Collections are defined, contain no absent elements and may be empty unless a rule requires otherwise. Guard first or last access. Positions start at one.
- Java `String`, `boolean` and `int` map to `String`, `Boolean` and `Integer`. Counters abstract Java integer ranges within the simulation. `void` indicates no returned value. A required input describes a normal typed call. Defensive rejection of null, blank, unknown or unauthorised input is covered separately in BR14. Well-typed rejected requests remain in scope.
- UML Decimal and Java `BigDecimal` map to `Real` for exact numeric comparisons. Scale and rounding play no role. UML `DateTime` denotes a UTC instant with Java `Instant` equality and ordering. No calendar arithmetic is assumed. Each check reads its injected clock. A day here is 86,400 seconds.
- Compare stored identifiers by case-sensitive string value. `DomainValues.requireText` rejects null and checks the Java-trimmed value for blankness before storage. Service lookups use the supplied keys. `transmitTo` requires a nonblank submission ID unchanged by Java trim before reservation. Compare installed package, owning referral, live destination and pending result by object identity. A detached view shares business IDs without becoming another managed object.
- Evaluate structural rules over established objects at stable boundaries. Construction, uninstalled packages, provisional replies and in-flight dispatch are separate phases. One single-threaded `ReferralRegistry` serves all sessions in one simulated application run. No persistent, cross-run or concurrent uniqueness claim is made.

### Enumerations

| Type | Complete literals from D03 and Java |
|---|---|
| DeliveryMode | WEB_SERVICE, LEGACY |
| PackageStatus | DRAFT, PREPARED |
| ReferralStatus | DRAFT, PREPARED, VALIDATED, FAILED, UNKNOWN, CONFIRMED |
| TransmissionOutcome | CONFIRMED, FAILED, UNKNOWN |

## Original classifier attributes

Java paths below are relative to [uk.ac.lhm.referral](../../src/main/java/uk/ac/lhm/referral/). Unqualified domain types live in [domain](../../src/main/java/uk/ac/lhm/referral/domain/). Attribute names map to same-name Java accessors unless specified. Association ends are listed separately. Added observations do not change visibility or introduce Java methods.

| Figure 2 classifier | Typed properties | Java mapping and refinement |
|---|---|---|
| Person | `name:String` | Abstract superclass |
| Patient | `patientId:String`, `notificationEnabled:Boolean` | Extends Person. Preference added by D06 |
| Practitioner | `practitionerId:String`, `authorised:Boolean` | Extends Person. Read via `isAuthorised()` |
| MedicalCentre | `centreId:String`, `centreName:String`, `deliveryMode:DeliveryMode` | Stable live instance from registry |
| MedicalDocument | `documentId:String`, `title:String`, `shareAuthorised:Boolean`, `lastVerified:DateTime[0..1]` | Sharing via `isShareable()` |
| Referral | `referralId:String`, `reason:String[0..1]`, `createdAt:DateTime`, `status:ReferralStatus`, `externalCharge:Real[0..1]` | Figure 2 shows String for reason. D02 permits absence before validation. See BR08 |
| ReferralPackage | `packageId:String`, `preparedAt:DateTime[0..1]`, `status:PackageStatus` | Implements IReferralPackageService. Timestamp present exactly in PREPARED |
| SpecialistReferralPackage | `specialty:String` | Extends ReferralPackage. Constructor strips text, rejects null and can represent blank. Service rejects blank earlier |
| TransmissionReceipt | `receiptId:String`, `submissionId:String`, `attemptNo:Integer`, `sentAt:DateTime`, `outcome:TransmissionOutcome` | Immutable, receipt ID is `RCPT-` followed by submission ID |
| IReferralExchange | No data attributes | Domain interface |
| WebServiceGateway | `endpoint:String` | [integration](../../src/main/java/uk/ac/lhm/referral/integration/), implements ModeSpecificExchange, WEB_SERVICE |
| LegacySystemGateway | `connectionId:String` | Same package and interface, LEGACY |
| ReferralManagementSystem | No original data attributes | [service](../../src/main/java/uk/ac/lhm/referral/service/), implements IReferralService. Session observations below |

## Association roles

Multiplicities follow the left and right classifier order in Table 4. A role is written on its **navigation source** and takes the multiplicity of its target. Only the named directions are available. No implicit patient, practitioner, centre, document or provider inverse lists are assumed.

| Original relationship | Left : right | Typed navigation and Java representation |
|---|---|---|
| Patient–Referral | 1 : 0..* | `Referral.patient:Patient` via `patient()` |
| Practitioner–Referral | 1 : 0..* | `Referral.practitioner:Practitioner` via `practitioner()` |
| MedicalCentre–Referral | 1 : 0..* | `Referral.centre:MedicalCentre` via `centre()` |
| Patient–MedicalDocument | 1 : 0..* | `MedicalDocument.patient:Patient` via `patient()`. Patient-scoped history comes from the document component |
| Referral–ReferralPackage | 1 : 0..1 | `Referral.referralPackage:ReferralPackage[0..1]`, `ReferralPackage.referral:Referral` via matching accessors. Exclusive composition after installation |
| Referral–TransmissionReceipt | 1 : 0..* | `Referral.receipts:Sequence(TransmissionReceipt)` via `receipts()`. `TransmissionReceipt.referral:Referral` is the logical owner identified by the private owner key and recorded membership. No Java back-pointer |
| ReferralPackage–MedicalDocument | 0..* : 0..* | `ReferralPackage.documents:OrderedSet(MedicalDocument)` via `documents()` over insertion-ordered map values. BR04 additionally requires ID uniqueness. References only |
| ReferralPackage–IReferralExchange | 0..* : 0..1 | `ReferralPackage.gateway:IReferralExchange[0..1]` models the private field assigned by `setGateway`. Figure 4's hollow diamond permits reuse under Figure 2 and Table 4. Views omit it |

`Sequence` preserves order and does not imply uniqueness. `OrderedSet` preserves order and object uniqueness. `Set` has unique members and no relevant order. Java list copies do not expose writable associations. The dashed service dependencies confer no ownership.

## Side-effect-free domain queries

These operations and the property reads above observe state only. Evaluate a time-sensitive query at its own observation time. Neither prior success nor PREPARED guarantees continuing eligibility.

| Owner | Signature | Meaning |
|---|---|---|
| Practitioner | `isAuthorised():Boolean` | Practitioner flag, distinct from session access |
| Patient | `hasReceivedNotification(referralId:String):Boolean` | Live patient's recorded delivery, distinct from a registry claim |
| MedicalDocument | `belongsTo(patientId:String):Boolean`, `isShareable():Boolean` | Owner ID equality and sharing flag |
| MedicalDocument | `isCurrent():Boolean`, `isSnapshot():Boolean` | Verification present between document clock time minus 30 days and that time, inclusive. Missing, future or older fails. Snapshot flag identifies historical views |
| ReferralPackage | `isComplete():Boolean` | Nonempty selection with each local record eligible under BR06. Inherited unchanged |
| Referral | `validate():Boolean` | Prepared and complete package, authorised practitioner and present reason. Constructors and edits enforce party and charge validity. No external lookup or status write |
| Referral | `readiness():ReferralStatus` | VALIDATED if referral status is VALIDATED, otherwise PREPARED if its package is prepared, otherwise DRAFT |
| Referral | `effectiveOutcome():TransmissionOutcome[0..1]` | Absent before any receipt. Use the last stored resolution only if its submission ID matches the latest receipt. Otherwise use that receipt's outcome |
| TransmissionReceipt | `isSuccessful():Boolean` | Recorded outcome is CONFIRMED |
| ModeSpecificExchange | `deliveryMode():DeliveryMode` | Java subinterface of IReferralExchange. The two concrete adapters declare constant modes. A plain exchange supplies no such guarantee |

### Additional state and logical observations

These declarations support BR02, BR05 and BR09–BR14. Private fields denote observations of trusted state. Logical helpers describe values at a particular check or interaction within one call. They are specification vocabulary only. They never execute Java callbacks, read future replies or imply a persistent event log.

| Context | Typed state or helper | Meaning and source |
|---|---|---|
| String | `nonblank():Boolean` | Logical test for a defined string containing a non-whitespace character under Java `String.isBlank` semantics. Guard optional values first |
| String | `isTrimmed():Boolean` | Logical query for a defined key equal to its Java `trim()` result. This tests the supplied value without rewriting it. Bound to `DomainValues.requireSubmissionId` |
| MedicalDocument | `observedAt:DateTime` | Logical reading of the document clock for this check, fixed on a historical view |
| Referral | `resolutions:Sequence(TransmissionResolution)` | Ordered immutable decisions exposed by `resolutions()`, initially empty |
| TransmissionResolution | `centreId:String`, `referralId:String`, `submissionId:String`, `outcome:TransmissionOutcome` | Java record. Provider replies can be UNKNOWN. Only matching CONFIRMED or FAILED evidence is stored, once per uncertain submission |
| Referral | `readOnly:Boolean`, `dispatch:Dispatch[0..1]`, `now():DateTime` | Private view flag, active inner object and owner clock |
| Dispatch | `submissionId:String`, `attemptNo:Integer`, `sentAt:DateTime`, `reception:TransmissionOutcome[0..1]`, `result:TransmissionReceipt[0..1]` | `Referral.Dispatch` reserves count plus one and time. Reception absent before claim, UNKNOWN during uncertainty, then definitive if acknowledged. Result absent until finish |
| ReferralManagementSystem | `practitioner:Practitioner`, `registry:ReferralRegistry`, `notification:IPatientNotification[0..1]`, `reconciliation:ITransmissionReconciliation` | Injected session and providers |
| ReferralRegistry | `referrals:Set(Referral)`, `reviewedReferrals:Set(String)`, `notificationClaims:Set(String)` | Live map values and two private sets of referral IDs. A claim can mean success, pending delivery or uncertainty |
| ReferralRegistry | `submissionSequence:Integer`, `submissionPending:Boolean`, `find(id:String):Referral[0..1]`, `historyReviewed(referralId:String):Boolean` | Committed counter, synchronous reservation guard, map read and review membership |
| ReferralRegistry | `editableWorkflows(patientId:String, practitionerId:String):Set(String)` | Order-independent projection of the Java list of matching referral IDs with effective outcome absent or FAILED. Separate domain lock during dispatch |
| ReferralManagementSystem | `permitted(id:String):Patient[0..1]`, `destination(id:String):MedicalCentre[0..1]` | Logical observations of `permittedPatient` and registry centre lookup. Unavailable or denied gives absence. Use current patient for preference |
| ReferralManagementSystem | `historyFor(patientId:String):Sequence(MedicalDocument)[0..1]` | Logical successful filtered history in provider order. Absence denotes failed retrieval, distinct from an empty sequence |
| ReferralManagementSystem | `eligibleRecord(documentId:String, patientId:String):MedicalDocument[0..1]` | Logical live result of `eligible` in this session. Absent on failed fetch, wrong ID or owner, snapshot, restricted, stale or provider denial |
| ReferralManagementSystem | `sameEvidence(selected:MedicalDocument, fresh:MedicalDocument):Boolean` | Derived comparison in `currentEvidence` using both IDs, title, sharing and optional verification time, after BR05 eligibility |
| ReferralManagementSystem | `route(mode:DeliveryMode):ModeSpecificExchange[0..1]` | Read of `gateways` map. Recheck declared mode at selection and dispatch |
| ReferralManagementSystem | `resolutionReply:TransmissionResolution[0..1]`, `notificationReply:Boolean[0..1]` | Per-call observations of designated lookup and optional notification. Absent if no reply. False means definite notification failure only when invoked |
| ReferralManagementSystem | `exchangeCalls:Integer`, `lookupCalls:Integer`, `notificationCalls:Integer` | Per-call invocation counts for exchange transmit, reconciliation lookup and notification provider respectively. Zero when skipped. Interaction evidence comes from collaborators |
| ReferralManagementSystem | `reports:Sequence(String)` | Logical sequence of diagnostic messages offered to the consumer during the call. Consumer failure does not undo the operation |

A referral snapshot fixes the owner clock and copies the patient, centre and installed package, preserving subtype and immutable history. Document views freeze their own clock, including in returned medical history. A view can answer historical queries but cannot authorise a new attachment, mutate the managed referral or stand in for the live destination. Compare a service result to managed state by IDs and exposed values. Do not count snapshot copies as new owners.

## Operation contexts

The next signatures identify operations whose behaviour can be specified. They are **excluded from query expressions**, including apparently read-only calls that cross service or provider boundaries. See [BR14](#br14-decision-table) for failure effects.

### Seven original operations

Figure 2 and Figure 5, implemented by [ReferralManagementSystem](../../src/main/java/uk/ac/lhm/referral/service/ReferralManagementSystem.java) through `IReferralService`. Java lists become sequences. The service returns views or immutable results.

| Signature | Principal rules |
|---|---|
| `initiateReferral(patientId:String, practitionerId:String, centreId:String):Referral` | BR01–BR03 |
| `reviewMedicalHistory(patientId:String):Sequence(MedicalDocument)` | BR02, BR05 |
| `attachDocument(referralId:String, documentId:String):Boolean` | BR02, BR04–BR05, BR14 |
| `preparePackage(referralId:String):Boolean` | BR06–BR07, BR14 |
| `validateReferral(referralId:String):Boolean` | BR08, BR14 |
| `submitReferral(referralId:String):TransmissionReceipt` | BR05, BR08–BR14 |
| `notifyPatient(referralId:String):Boolean` | BR13–BR14 |

### Concrete service refinements

| Signature | Decision and scope |
|---|---|
| `initiateSpecialistReferral(patientId:String, practitionerId:String, centreId:String, specialty:String):Referral` | D13, shared initiation |
| `setReferralReason(referralId:String, reason:String):Boolean` | D02, controlled edit |
| `setExternalCharge(referralId:String, amount:Real[0..1]):Boolean` | D02, absence clears charge |
| `removeDocument(referralId:String, documentId:String):Boolean` | Correction path for selected evidence |
| `reconcileReferral(referralId:String, submissionId:String):TransmissionOutcome` | D09, new effective outcome or recorded decision on replay |
| `getReferralSnapshot(referralId:String):Referral` | Authorised read-only copy |

### Domain and component operations

| Owner | Signatures | Boundary |
|---|---|---|
| Patient | `receiveNotification(referralId:String):void` | Live enabled recipient |
| MedicalCentre | `receivePackage(pkg:ReferralPackage, submissionId:String):Boolean` | One reception claim per dispatch |
| Referral | `recordReceipt(receipt:TransmissionReceipt):void`, `applyResolution(decision:TransmissionResolution):void` | Separate history writes |
| Referral | `installPackage(pkg:ReferralPackage):void`, `changeReason(value:String):void`, `changeExternalCharge(amount:Real[0..1]):void`, `invalidateReadiness():void`, `markValidated():Boolean` | Guarded state changes |
| ReferralPackage and IReferralPackageService | `addDocument(doc:MedicalDocument):void`, `prepare():Boolean`, `transmitTo(centre:MedicalCentre, submissionId:String):TransmissionReceipt` | SpecialistReferralPackage overrides only preparation among these operations |
| ReferralPackage | `setGateway(gateway:IReferralExchange):void`, `removeDocument(documentId:String):Boolean`, `createReceipt(submissionId:String, outcome:TransmissionOutcome):TransmissionReceipt` | Configuration, correction and provisional receipt creation |
| IReferralExchange and both gateways | `transmit(pkg:ReferralPackage, centre:MedicalCentre, submissionId:String):TransmissionReceipt` | One selected route. Referral has no transport operation |
| IClinicalDocumentAccess | `fetchHistory(patientId:String):Sequence(MedicalDocument)`, `fetchDocument(documentId:String):MedicalDocument[0..1]`, `verifyEligibility(documentId:String, patientId:String, practitionerId:String):Boolean` | Session-scoped simulated EDMS. Denied history may throw |
| IPatientNotification | `notifyPatient(patientId:String, referralId:String):Boolean` | Recipient ID supplied by service |
| ITransmissionReconciliation | `lookup(centreId:String, referralId:String, submissionId:String):TransmissionResolution[0..1]` | Trusted simulation, potentially consumes a reply |

## Interpreting an attempt

The registry generates R and PKG identifiers from creation order and S identifiers from the next submission counter, padded to at least three digits. An outstanding candidate blocks nested submission. The registry advances only on return of a receipt. The live package checks destination and mode before reservation. A provisional receipt must match owner, submission, number and time. Confirmation needs a positive acknowledgement. The domain accepts a definite failure with negative acknowledgement or before any centre reception claim. A missing, inconsistent or exceptional exchange reply after delegation falls back to UNKNOWN.

Only the exact finished result may be recorded. Recording closes dispatch and sets referral status to the corresponding outcome. Preparation may remain present after transmission. Resolution changes status and effective interpretation without changing receipt history. Subsequent preparation or validation can change status while effective FAILED still describes the latest attempt. These distinctions govern BR10–BR13.

## BR14 decision table

Clearing readiness sets both statuses to DRAFT and removes the preparation timestamp. It preserves receipts, resolutions and any effective failure. None of these cases creates an attempt.

| Event | Observable effect |
|---|---|
| Denied access, invalid input, duplicate or ineligible addition, absent removal | Preserve selection, details and readiness. Use generic denial for sensitive identity or access failures. |
| Accepted reason or charge setter, including clearing charge or resupplying a valid value | Store the value and clear readiness. |
| Accepted addition or removal | Change only the requested selection and clear readiness. Review grants persist. |
| Validation lacks required details but evidence remains prepared and complete | Return false and keep preparation. |
| Preparation fails its content checks or validation detects obsolete prepared evidence | Return false and clear obsolete readiness. Passage of time alone triggers no write. |
| Submission detects changed evidence or failed domain validation after the status and destination checks | Clear readiness and reject. Selected records remain available for correction. |
| Wrong status, blocked outcome, missing destination or incompatible route | Reject without a new receipt. A late route failure can leave a gateway assigned. No general rollback of every field is assumed. |

Expected non-Boolean workflow rejection raises `ReferralWorkflowException` separately from normal results. Invalid direct domain calls can raise argument, null or lifecycle exceptions. Once delegated, lost or unreliable replies yield an actual UNKNOWN receipt. A failed transmission is a normal submission result.

