# Filter Pipeline Map

How transaction filters are built and overwritten across screens and cards, and the two bugs fixed in this review.

## 1. Records screen — layered FilterManager

Each screen/account owns a `FilterManager` that folds named layers with **later-inserted layers winning** field-by-field via `overlayWith` (`FilterManager.kt:79-83`). A one-time navigation preset must seed the same key the user's own edits use (`"manual"`), never its own permanent layer — fixed in `84fe91b7`.

```mermaid
flowchart TB
    subgraph layers["FilterManager.activeFilters (insertion order)"]
        direction TB
        L1["\"account_scope\" layer<br/>(AccountDetailViewModel — a true lock)"]
        L2["\"manual\" layer<br/>(user edits + seeded nav presets)"]
    end
    L1 -->|overlayWith, field-by-field| L2
    L2 -->|fold result| MF["mergedFilter: StateFlow&lt;TransactionFilter&gt;"]
    MF --> UI["Records list query"]

    NAV["Nav preset e.g. Account Detail → Records"] -->|setRecordsMode transient=true, filter| M2["transientFilterManager.setFilter(\"manual\", filter)"]
    M2 -. "overwrites, doesn't layer under" .-> L2
    RESET["FilterEvent.Reset"] --> CLR["resetToInitialFilter() + transientFilterManager.clear()"]
```

**Why this shape:** `overlayWith` treats a cleared field (`null`) as "inherit from below." A preset in its own layer under `"manual"` would keep reasserting itself every time the user cleared a field back to unconstrained — tapping "select all accounts" would flash correct, then snap back. Seeding straight into `"manual"` makes the first real edit fully replace the preset, like any other edit.

## 2. A card's own filter — per-card config vs. the screen's timeline

Every `CardConfig` carries its own `filter: TransactionFilter` and `filterRules: CardFilterRules`. A hosting screen can additionally force its own timeline onto every card via `ScreenContext.ownsTimeline(commonFilterEnabled)` (`CardConfig.kt:49-54`) — `DASHBOARD` never does, `ACCOUNTS_VIEW` always does, `ANALYTICS`/`ACCOUNT_DETAIL` depend on their screen's "Common Filter" toggle.

```mermaid
flowchart LR
    CFG["CardConfig.filter<br/>(persisted per card instance)"] --> DISP
    SCREEN["ScreenContext.ownsTimeline(commonFilterEnabled)<br/>DASHBOARD=false · ACCOUNTS_VIEW=true · ANALYTICS/ACCOUNT_DETAIL=toggle"] --> GATE{"screenOwnsTimeline?"}
    GATE -->|"false"| DISP["computeDisplayFilter()<br/>→ card's own timelineRange shown"]
    GATE -->|"true"| OVR["configFilter.copy(timelineRange = inheritedFilter.timelineRange)<br/>CardLayoutProps.kt:37-43"]
    OVR --> RENDER["Card renders with screen's timeline"]
    DISP --> RENDER

    GATE -->|"true, also must gate"| SHEET["disableFilterSheet<br/>AeonCardList.kt:116"]
    SHEET -->|"now defaults to cardInput.screenOwnsTimeline<br/>(was a separately hand-wired bool — fixed)"| SHEETOFF["filterSheet + quick timeline selector disabled"]
    SHEETOFF -.->|"blocks edits from reaching"| CFG
```

### Bugs found & fixed in this review

- **`AeonExpressiveCard.kt:425,571`** — the quick timeline-period selector rendered whenever `timelineMode` was on, with no check of `filterEnabled` (the subtitle filter-sheet entry point at line 409 already checked it). On a screen that owns the card's timeline, tapping the chevrons would still call `onFilterChange` and persist a change the screen was supposed to own exclusively — corrupting the card's stored config. Dormant today (no card sets `timelineMode = true` yet), but now gated: `if (timelineMode && filterEnabled && filter != null && onFilterChange != null)`.
- **`AeonCardList.kt:116`** — `disableFilterSheet` was a parameter each screen had to remember to hand-wire in sync with `CardInput.screenOwnsTimeline` (only `AnalyticsScreen.kt:320` actually did, by manually passing `commonFilterEnabled`). Changed its default to `cardInput.screenOwnsTimeline` itself, so the invariant documented in `CardConfig.kt:49-54` is now structurally enforced instead of relying on every future call site remembering to copy it. AnalyticsScreen's now-redundant manual pass was removed.

## 3. Tap a card → open Records, pre-filtered

Every card type that opens Records on tap funnels through one chokepoint — verified clean, no divergent path and no analog of bug #1 above.

```mermaid
sequenceDiagram
    participant Card as Dashboard/Account/Analytics card
    participant CB as CardCallbacks.onRecordsClick(TransactionFilter)
    participant Nav as NavHostController.navigateToRecords()
    participant Route as TransactionListRoute.filterJson (URL-encoded)
    participant Screen as TransactionListScreen
    participant VM as TransactionViewModel

    Card->>CB: tap (budget / category / account / ...)
    CB->>Nav: navigateToRecords(filter, topLevel=false)
    Nav->>Route: Json.encodeToString(filter) → encoded route arg
    Route->>Screen: decode filterJson → TransactionListConfig.filterJson
    Screen->>VM: setRecordsMode(transient=true, filter)
    VM->>VM: transientFilterManager.setFilter("manual", filter)
    Note over VM: same fixed path as §1 — seeds "manual",<br/>not a permanent layer, so the first user<br/>edit fully replaces the preset
    VM-->>Screen: mergedFilter (StateFlow) drives the list
```

Same convergent path for: Account Detail → Records, Loan/Budget/Planned-payment detail → Records, saved-filter "Open", and the home-screen widget deep link.

## Full inventory — update / delete / overwrite / execute

### UPDATE — a filter field changes from direct user action

| Context | File:line | What happens |
|---|---|---|
| Records screen filter sheet | `FilterSheetContent.kt:131,270,445` | User edits fields → `onFilterEvent(FilterEvent.Apply(newFilter))` |
| Records screen timeline pill | `TransactionFilterPill.kt:303` | Period chip tap → `FilterEvent.UpdateTimeline(range)` |
| Records screen saved-filter apply | `FilterSheetContent.kt:265-270` | `filterRules.normalize(saved.filter)` then `Apply` |
| Records screen manual filters (account/category/type) | `TransactionViewModel.kt:463-497` | `setAccountFilter`/`setCategoryFilter`/etc. → `updateRecordsFilter(current.copy(...))` |
| Event routing (Records/Dashboard/AccountDetail) | `TransactionListScreen.kt:171` | `FilterEvent.Apply -> viewModel.updateRecordsFilter(event.filter)` |
| Analytics common filter | `AnalyticsScreen.kt:397-402` | `FilterEvent.Apply/UpdateTimeline -> viewModel.updateScreenFilter(...)` |
| Analytics `updateScreenFilter` | `AnalyticsViewModel.kt:104` | Writes the screen-level filter driving `commonFilterEnabled` cards |
| Any card's own filter sheet/pill | `AeonExpressiveCard.kt:727-736` | Card-local `onFilterEvent` → `Apply`/`UpdateTimeline` → `currentOnFilterChange.value.invoke(...)` |
| Card quick timeline selector | `AeonExpressiveCard.kt:428,574` | Chevron tap → `onFilterChange(filter.copy(timelineRange = it))` (gated by `filterEnabled`, fixed) |
| Card settings sheet (flip-card config) | `AeonCardSettingsSheet.kt:59-93` | `FilterEvent.Apply -> onFilterChange(event.filter)`, flows to `CardUpdateHandler.updateCardXxxFilter` |
| Per-card-type persisted filter write | `CardUpdateHandler.kt:182,223,240,281,298,326,340,354` | `updateCardNetWorthFilter`/`updateCardCurrencyBalancesFilter`/etc. → `cardRepository.updateCard(...)` |
| Widget config | `WidgetConfigComponents.kt:169-172` | `FilterEvent.Apply -> onFilterChange(event.filter)` |
| Reports screen filter | `ReportsViewModel.kt:133` | `edit { it.copy(filter = RULES.normalize(filter)) }` |

### DELETE / RESET — a filter gets cleared

| Context | File:line | What happens |
|---|---|---|
| Records screen global Reset | `TransactionListScreen.kt:174` → `TransactionViewModel.kt:524-530` | `resetToInitialFilter()`: sets `PERSISTENT` mode, `updateRecordsFilter(_initialFilter.value)`, `transientFilterManager.clear()` |
| Records transient nav-preset clear | `TransactionViewModel.kt:524-530` (same call) | Clears the "manual"-seeded preset layer entirely |
| Card filter-sheet Reset | `FilterSheetContent.kt:182,294` | `onFilterEvent(FilterEvent.Reset)` |
| Card-level Reset handling | `AeonExpressiveCard.kt:736`, `AeonCardSettingsSheet.kt:60,93` | `FilterEvent.Reset -> onFilterChange(baseFilter)` — reverts to the card type's default filter |
| Widget config Reset | `WidgetConfigComponents.kt:172` | `onFilterChange(TransactionFilter(timelineRange = filter.timelineRange))` |
| Account Detail: per-visit filter wipe on save | `CardRepositoryImpl.kt:175-180` + `CardConfig.kt:742` (`withClearedFilter`) | `resetAllCardFilters(ACCOUNT_DETAIL)` maps every card to its default filter so edits never persist across visits |
| Analytics: explicit reset-all-cards action | `AnalyticsViewModel.kt:112`, `AnalyticsRoutes.kt:195` | Calls `cardRepository.resetAllCardFilters(ScreenContext.ANALYTICS)` |
| `FilterManager` primitive clear/remove | `FilterManager.kt:36-39,60-63` | `removeFilter(key)` / `clear()` — recomputes `mergedFilter` from remaining layers |
| Account Detail's own `FilterManager` instance | `AccountDetailViewModel.kt:83` | Owns its own `FilterManager().apply{...}` (separate from Records') |

### OVERWRITE — one filter source replaces or layers over another

| Context | File:line | What happens |
|---|---|---|
| Records screen layering | `FilterManager.kt:79-83` | `mergeFilters` folds layers via `overlayWith`, **later-inserted layer wins** field-by-field |
| Nav-preset → Records | `TransactionViewModel.kt:505-522` (`setRecordsMode`) | Seeds preset into `"manual"` key directly (not a separate layer) so the first user edit fully replaces it — the `84fe91b7` fix |
| Mode switch (persistent vs transient) | `TransactionViewModel.kt:147-151` | `recordsFilter` swaps which `FilterManager.mergedFilter` is observed based on `_navigationMode` |
| Card vs screen timeline | `FilterResolution.kt:16-34` (`resolveEffectiveFilter`) | `inheritedFilter.merge(cardFilter)`; if `screenOwnsTimeline`, inherited timeline always wins (even AllTime); else inherited wins only when not AllTime, card's is fallback |
| Rule-constrained normalize | `FilterResolution.kt:33` → `CardFilterRules.kt:68` (`normalize`) | Forces/clamps fields per `CardFilterRules` (forced values, allowed sets) after the merge |
| Display-only override (no persistence) | `CardLayoutProps.kt:37-43` (`computeDisplayFilter`) | `configFilter.copy(timelineRange = inheritedFilter.timelineRange)` when `screenOwnsTimeline`, shown but not written back |
| Rule layering (screen rules over card rules) | `CardFilterRules.kt:96` (`layeredWith`) | Combines a card's own rules with screen-supplied constraints, used in `AeonCardList.kt` `CardItem` |
| Categorical forbidden-item stripping | `CardFilterRules.kt:157-159` (`Filtered.apply`) | `current?.minus(forbidden)` — only strips from an explicit selection, no-op on `null`/unconstrained |
| `disableFilterSheet` invariant (structural, post-fix) | `AeonCardList.kt:116` | Now defaults to `cardInput.screenOwnsTimeline` — the "screen forces timeline" state automatically disables the sheet rather than needing manual sync |

### EXECUTE — a resolved filter is actually applied to produce data

| Context | File:line | What happens |
|---|---|---|
| Every dashboard/analytics/account-detail card compute | `FilterResolution.kt:16` called from `CardAggregationService.kt:57,171,226,265,326,451,525,629,775` and `CategorySpendingTrendCardComputer.kt:40`, `IncomeExpenseBarCardComputer.kt:54`, `CashFlowComparisonCardComputer.kt:56`, `PlannedPaymentsCardComputer.kt:24`, `TagUpSetPlotCardComputer.kt:39` | Each `compute()` resolves the effective filter, then runs its aggregation/query to build `CardRenderData` |
| Records screen transaction list | `TransactionViewModel.kt:267-296` (`transactionsWithBalance`) | Combines `recordsFilter` + accounts/categories/search → `TransactionFilterService.filterTransactionsWithBalance(absoluteTxs, effectiveFilter)` |
| Records screen balance-scoped history | `TransactionViewModel.kt:298-319` (`scopedHistoryWithBalance`) | Filters by `timelineRange`/`accountIds` derived from `recordsFilter` |
| Records screen upcoming payments | `TransactionViewModel.kt:321-362` | Uses `recordsFilter.timelineRange` to bound `PlannedPaymentService.generateUpcoming` |
| Actual filter predicate logic | `TransactionFilterService.kt:135` (`filterTransactionsWithBalance`) | The terminal predicate applying all `TransactionFilter` fields to the transaction list |
| Widget rendering | `NetWorthWidgetFetcher.kt:96` | Also runs `resolveEffectiveFilter()` to merge inherited + card filter before fetching |

**Single choke points:** all card computation funnels through `resolveEffectiveFilter()` (`FilterResolution.kt`); all Records-screen filtering funnels through `FilterManager.mergedFilter` → `TransactionFilterService.filterTransactionsWithBalance`; all UI filter edits funnel through the one `FilterEvent` sealed interface regardless of screen or card.

## Still correctly dormant, not a live bug

The `ownsTimeline` ↔ `CardFilterRules.timelineRule` conflict documented in `5ec4bb57` remains unreachable: the only live `disableFilterSheet` coupling is `AnalyticsScreen.kt`'s own toggle, and `ACCOUNT_DETAIL`/`ACCOUNTS_VIEW` have no live toggle wired to `ownsTimeline` yet. With the `AeonCardList.kt` fix above, a future screen that does wire one up now inherits the correct `disableFilterSheet` behavior automatically instead of needing to remember it.
