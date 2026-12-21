# Requirements Document

## Introduction

This spec (**FOR-11-08-package-material-procurement**) amends procurement for package projects. It
covers only what is not implemented yet. The existing procurement model stays the source of truth
(FOR-11-00 … FOR-11-06):

- `SourcingPath` already has `PACKAGE`, and the client already sees no money for `PACKAGE`
  positions (`PositionPriceVisibility`, FOR-11-00 R-audience).
- The standard path is `AGREED`: the manager issues a materials proforma, the position moves
  `IN_PROFORMA → CLIENT_PAID → WITH_BUYER` when the proforma is paid (FOR-11-03, FOR-11-06).
- WORKS payments are schedule tranches (`ClientPaymentEntity.kind = WORKS`, FOR-06-07). There is no
  separate "works proforma" document.

What changes:

1. Estimate sync creates **two positions** for a material that is partly in the package: a
   `PACKAGE` position for the package quantity and an `AGREED` position for the rest.
2. A client-approved `PACKAGE` position reaches the buyer board only when the manager **funds it
   from paid works money**, within a cap. The action is blocked above the cap.
3. The buyer sees the package flag and the catalog price next to the supplier purchase price.
4. Over-package positions follow the standard proforma flow, unchanged.

Depends on **FOR-05-15-package-estimate-pricing** (package rows with `maxQty`, client approval of
package rows).

### Decisions taken with the product owner

| # | Question | Decision |
|---|---|---|
| D1 | Which money funds package materials | Paid WORKS payments of a package project. A separately issued materials proforma follows the standard flow |
| D2 | Budget | `Unallocated = Σ paid WORKS (gross) − revenue of approved works (gross)`; up to half of it may fund package materials |
| D3 | Over the cap | The action is blocked |
| D4 | Mixed quantity | Two positions (package and over-package); the buyer may buy both in one order |
| D5 | Client prices | The client never sees prices of package materials |

## Glossary

- **Package_Project**: as in FOR-05-15 (`packageApplied = true`).
- **Package_Position**: a purchase position with `sourcingPath = PACKAGE`, created from an estimate
  row with `appliedFromPackage = true`.
- **Over_Package_Position**: the `AGREED` position of the same material for the quantity outside the
  package.
- **Paid_Works**: `Σ paidGross` of the project's `ClientPaymentEntity` rows with `kind = WORKS`.
- **Approved_Works_Revenue**: the confirmed value of approved work reports of the project
  (`PlanActualService` confirmed value, `WorkReportStatus.APPROVED`), converted to gross with the
  project VAT rate.
- **Unallocated**: `max(0, Paid_Works − Approved_Works_Revenue)`.
- **Funding_Cap**: `0.5 × Unallocated`.
- **Funded_Total**: the sum of active fundings of the project's Package_Positions.
- **Funding**: a record that links a Package_Position to paid works money, with a gross amount.
- **Catalog_Price**: the finishing material's `retailGross` (and `retailNet`) from the catalog.

## Requirements

### Requirement 1: Split positions from the estimate

**User Story:** As a manager, I want the package part and the extra part of a material to be
separate positions, so that each follows its own payment rule.

#### Acceptance Criteria

1. WHEN the estimate sync runs for a Package_Project, THE sync SHALL create one Package_Position per
   material for the total quantity of its `appliedFromPackage` rows.
2. THE sync SHALL create one Over_Package_Position per material for the total quantity of its other
   rows, as today (`AGREED`).
3. THE two positions SHALL have different source keys (`M:<materialId>:PKG` and `M:<materialId>`),
   so a re-sync updates each one separately.
4. WHEN a material has no package rows, THE sync SHALL behave as today.
5. THE buyer MAY order a Package_Position and an Over_Package_Position of the same material in one
   external order; no new rule is added for this.

### Requirement 2: Client approval of package positions

**User Story:** As a manager, I want a package material to be approved by the client before it can
be bought.

#### Acceptance Criteria

1. A Package_Position SHALL be eligible for funding only in status `ACCEPTED` (approved by the
   client, through FOR-11-02 or the FOR-05-15 offer-page choice).
2. THE existing manual edge `PACKAGE: PLANNED → WITH_BUYER` and the `SEND_TO_BUYER` planner action
   SHALL be removed for Package_Projects; the funding action replaces them.

### Requirement 3: Fund a package position from paid works money

**User Story:** As a manager, I want to mark a client-approved package material as paid from the
works money the client already paid, instead of issuing a new proforma.

#### Acceptance Criteria

1. THE planner and the material card SHALL offer the action "Fund from paid works" to MANAGER and
   ADMIN for a Package_Position in status `ACCEPTED` of a Package_Project.
2. THE funding amount SHALL be `plannedPurchasePrice × quantity` converted to gross, or
   `Catalog_Price × quantity` when no planned purchase price is set.
3. WHEN `Funded_Total + amount > Funding_Cap`, THE system SHALL reject the action with 409
   `error.packageFunding.capExceeded`, and SHALL not change the position.
4. WHEN the action succeeds, THE system SHALL store a Funding row and move the position to
   `WITH_BUYER` through a new system edge `PACKAGE: ACCEPTED → WITH_BUYER`.
5. THE funding dialog SHALL show Paid_Works, Approved_Works_Revenue, Unallocated, Funding_Cap,
   Funded_Total, the amount of this position and the remaining cap.
6. WHEN the position gets an actual purchase price (ordered), THE Funding amount SHALL be updated to
   `actualPurchasePrice × orderedQuantity` (gross).
7. WHEN a funded position is cancelled before it is ordered, THE system SHALL reverse its Funding
   (`reversedAt` set) and exclude it from Funded_Total.
8. THE cap check SHALL run in the same transaction as the insert and lock the project's fundings,
   so two parallel actions cannot exceed the cap.
9. A Package_Position SHALL NOT be added to a materials proforma.

### Requirement 4: Over-package positions

**User Story:** As a manager, I want the extra quantity to be paid by the client before we buy it.

#### Acceptance Criteria

1. AN Over_Package_Position SHALL follow the standard `AGREED` flow: proforma, payment, then the
   buyer board. It SHALL NOT be eligible for funding.

### Requirement 5: Buyer view

**User Story:** As a buyer, I want to see that a material comes from the package and compare its
catalog price with the supplier price.

#### Acceptance Criteria

1. THE board card, the planner row and the material card SHALL show a "Package" badge for a
   Package_Position.
2. THE price table of a Package_Position SHALL show the Catalog_Price (unit and total) next to the
   planned and actual purchase price, and the difference between them.
3. THE Catalog_Price row SHALL be visible only to the `STAFF_FULL` audience.

### Requirement 6: Client view

**User Story:** As a client, I do not see prices of package materials.

#### Acceptance Criteria

1. THE client views (approvals page, offer, deliveries) SHALL show no money for a Package_Position,
   including the funding amount.
2. THE client views SHALL show the Over_Package_Position with its price as today.

### Requirement 7: Notifications

#### Acceptance Criteria

1. WHEN a Package_Position is funded, THE system SHALL notify every user with role BUYER and the
   active project managers with type `notification.position.packageFunded`, params `{material,
   project}`, and a deep link to the board card.
2. THE notification SHALL be emitted only through the generic `NotificationService` after commit,
   and its type SHALL be registered in `message_templates` with RU and PL texts.

### Requirement 8: Localization

1. THE frontend SHALL add the keys below to `pl.json` and `ru.json`; the backend SHALL add the error
   key to `messages.properties` and `messages_ru.properties`. No new entity field needs RU/PL
   variants.

| Key | PL | RU |
|---|---|---|
| `procurement.package.badge` | Pakiet | Пакет |
| `procurement.package.fundFromWorks` | Opłać z wpłat za prace | Оплатить из оплаты за работы |
| `procurement.package.paidWorks` | Wpłacono za prace | Оплачено за работы |
| `procurement.package.approvedWorks` | Przychód z zatwierdzonych prac | Выручка по принятым работам |
| `procurement.package.unallocated` | Nierozdzielone | Нераспределено |
| `procurement.package.cap` | Limit na materiały pakietu (50%) | Лимит на пакетные материалы (50%) |
| `procurement.package.funded` | Już przeznaczono | Уже направлено |
| `procurement.package.remaining` | Pozostało | Осталось |
| `procurement.price.catalog` | Cena katalogowa | Каталожная цена |
| `procurement.price.catalogDiff` | Różnica z ceną zakupu | Разница с ценой закупки |
| `error.packageFunding.capExceeded` | Przekroczono limit: na materiały pakietu można przeznaczyć najwyżej połowę nierozdzielonych wpłat za prace. | Превышен лимит: на пакетные материалы можно направить не больше половины нераспределённой оплаты за работы. |
| `error.packageFunding.notEligible` | Tej pozycji nie można opłacić z wpłat za prace. | Эту позицию нельзя оплатить из оплаты за работы. |

| Template key | PL | RU |
|---|---|---|
| `notification.position.packageFunded` | Materiał z pakietu gotowy do zakupu: {material} ({project}) | Пакетный материал готов к закупке: {material} ({project}) |
