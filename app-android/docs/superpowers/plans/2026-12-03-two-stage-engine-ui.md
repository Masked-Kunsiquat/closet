# Two-stage engine UI (PR 3 of #147) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The user sees why a rule was relaxed, can let items in the wash into suggestions, and sees which suggested outfits need a quick wash.

**Architecture:**
- **The engine explains itself.** For each relaxed requirement, the engine reports whether including the wash would have let it keep that requirement. It reuses the exact page-size check that chose the kept set, so the note says "in the wash" only when washing would actually help.
- **The pipeline and ViewModel pass the result up.** The pipeline returns the engine result. The ViewModel turns it into plain notes and carries an "include the wash" choice through Regenerate.
- **The UI shows it.** It adds a switch on the weather sheet, a note block above the results and a label on each outfit card.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform (commonMain), Compose resources, Koin, kotlin.test with MockK (ViewModel tests).

**Spec:** `app-android/docs/superpowers/specs/2026-11-28-two-stage-engine-design.md`: §3 "What the user sees (PR 3)", resolution 2 (requirements triggered by what's owned, so the note can say why), resolution 4 and resolution 12. PR 2 (#156) is merged: `recommendDetailed` returns `EngineResult(combos, relaxed)`, and `EngineInput.includeWash` / `PipelineRequest.includeWash` exist.

## Global Constraints

- The engine stays pure: no I/O, no clock, no Android. Engine types live in `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/`.
- The note's copy is plain language, one line per relaxed requirement, in priority order: `OCCASION`, `FOOTWEAR`, `WARMTH`, `RAIN`, `NOT_TOO_WARM`.
- "Include items in the wash" is a switch on the weather sheet. It is off by default and lasts for that suggestion session only: every newly opened weather sheet starts off, and Regenerate keeps the session's value.
- An outfit containing any dirty item (`EngineItem.isClean == false`) shows a "Needs a quick wash" label.
- Strings go in `features/recommendations/src/commonMain/composeResources/values/strings.xml`, named `recs_*`. Placeholders are positional (`%1$s`).
- No ranking or requirement behaviour changes. `:features:recommendations:scoreboard` must pass against the current `Baseline.kt` with no re-record.
- Backticked test names must not contain commas.
- Commits are signed, with the session trailers. Never stage `.claude/settings.json`. Run one foreground Gradle invocation at a time.

**Exact copy** (string name → text):

| Name | Text |
|---|---|
| `recs_note_occasion_wash` | Your “%1$s” pieces are in the wash. Showing other occasions. |
| `recs_note_occasion_other` | Not enough “%1$s” outfits today. Showing other occasions. |
| `recs_note_footwear_wash` | No suitable shoes are clean. These outfits skip shoes. |
| `recs_note_footwear_other` | None of your shoes suit today. These outfits skip shoes. |
| `recs_note_warmth_wash` | Nothing warm enough is clean. These outfits may be cold. |
| `recs_note_warmth_other` | Your warm pieces don't combine for today. These outfits may be cold. |
| `recs_note_rain_wash` | Your rain-ready items are in the wash. These outfits skip rain gear. |
| `recs_note_rain_other` | Your rain gear doesn't fit today's other needs. These outfits skip rain gear. |
| `recs_note_not_too_warm` | These outfits may run warm for today. |
| `recs_weather_include_wash` | Include items in the wash |
| `recs_needs_wash_label` | Needs a quick wash |

## Review Focus

1. **The wash switch is on, and a requirement still relaxes.** The note must use the "other" wording; it must never say "in the wash" when the wash is already included. Test: Task 1, `with the wash included nothing is blamed on the wash`.
2. **Regenerate after the switch was turned on.** The next page keeps `includeWash = true`, and a newly opened weather sheet starts off again. Test: Task 3, `regenerate keeps the wash choice` and `a new session starts with the wash off`.
3. **The only shoes are open shoes on a cold day** (resolution 12). FOOTWEAR relaxes with the "other" wording, because washing wouldn't help. Test: Task 1, `open shoes on a cold day are not blamed on the wash`.
4. **The occasion is relaxed but no occasion name is known.** The engine always has the name when OCCASION is active, but the mapping must not crash on null. Test: Task 2, `an occasion note without a name is dropped`.
5. **The AI path replaces the page.** The notes still describe the requirement set the pool was built under, and dirty items in AI picks still get the label. Test: Task 3, `ai picks keep the run's notes`.

---

### Task 1: The engine reports which relaxed requirements the wash would have kept

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/EngineModels.kt` (`EngineResult`)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngine.kt` (`recommendDetailed`, `keptRequirements`)
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/EngineWashReasonTest.kt` (new)

**Interfaces:**
- Produces:
  - `data class EngineResult(val combos: List<OutfitCombo>, val relaxed: Set<Requirement>, val washWouldKeep: Set<Requirement> = emptySet())`.
  - `washWouldKeep ⊆ relaxed`.
  - KDoc: the relaxed requirements that the same greedy keep would have kept if `includeWash` were true. It is always empty when `input.includeWash` is already true.

**The algorithm (decided here):**
- `keptRequirements` exposes its `floor` (return a pair, or compute the floor once in `recommendDetailed` and pass it in).
- If `input.includeWash` is false and `relaxed` is non-empty:
  - let `washed = input.copy(includeWash = true)`;
  - run the same greedy keep on `washed`, with the same plan and the original `floor`: `keptWithWash`;
  - `washWouldKeep = relaxed ∩ keptWithWash`.
- Otherwise `washWouldKeep` is empty.
- The plan doesn't depend on wash status (resolution 2), so `planDay(input)` is reused. The extra passes run only on relaxed days.

- [ ] **Step 1: Write failing tests** in `EngineWashReasonTest`:
  - `dirty rain gear is blamed on the wash`: rain at a 6 °C low. The only rain-ready item is a dirty Raincoat; there are clean tops, bottoms and closed shoes. Assert `relaxed` contains RAIN and `washWouldKeep == setOf(RAIN)`.
  - `with the wash included nothing is blamed on the wash`: the same wardrobe with `includeWash = true`. Assert `washWouldKeep` is empty. RAIN is kept, so it isn't relaxed.
  - `open shoes on a cold day are not blamed on the wash`: a 4 °C low where the only footwear is clean Sandals. Assert `relaxed` contains FOOTWEAR and `washWouldKeep` doesn't contain it.
  - `a dirty occasion match is blamed on the wash`: occasion Work. The only Work-tagged tops are dirty; untagged items don't exist; Casual-only tops are clean. Assert `washWouldKeep` contains OCCASION.
  - `nothing relaxed means nothing blamed`: an easy day gives `relaxed` and `washWouldKeep` both empty.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*EngineWashReasonTest*" --console=plain -q` should FAIL, because `washWouldKeep` is unresolved.
- [ ] **Step 3: Implement** as specified. Update the `recommendDetailed` KDoc.
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q`. It should PASS, including `EnginePerformanceTest` (budget 1 s).
- [ ] **Step 5: Commit.** `feat(recs): the engine says which relaxed requirements the wash would keep (#147)`

### Task 2: The pipeline returns the engine result, and the notes model

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationPipeline.kt` (`run`, `recommend`)
- Create: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/model/RelaxationNote.kt`
- Modify: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/scoreboard/Scoreboard.kt` (use `.combos`)
- Test: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/RecommendationPipelineTest.kt` (update callers; add one test)
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/RelaxationNoteTest.kt` (new)

**Interfaces:**
- Consumes: `EngineResult(combos, relaxed, washWouldKeep)` from Task 1, and `EngineInput.occasion: EngineOccasion?`.
- Produces:
  - **The pipeline:**
    - `suspend fun run(request: PipelineRequest): EngineResult` returns `EngineResult(emptyList(), emptySet())` when there are no candidates.
    - `fun recommend(input: EngineInput, request: PipelineRequest): EngineResult` calls `engine.recommendDetailed(...)`.
  - **In `model/RelaxationNote.kt`:**
    - `data class RelaxationNote(val requirement: Requirement, val inWash: Boolean, val occasionName: String? = null)`;
    - `fun relaxationNotes(result: EngineResult, occasion: EngineOccasion?): List<RelaxationNote>`. It returns one note per `result.relaxed` requirement, in `Requirement.entries` order, with `inWash = requirement in result.washWouldKeep` and `occasionName = occasion?.name` for OCCASION. An OCCASION note with a null name is dropped. NOT_TOO_WARM always has `inWash = false`.

- [ ] **Step 1: Write failing tests:**
  - **In `RelaxationNoteTest`:**
    - `notes follow priority order`: relaxed `{RAIN, OCCASION, WARMTH}` gives requirements `[OCCASION, WARMTH, RAIN]`.
    - `in wash comes from the engine`: `washWouldKeep = {RAIN}` gives RAIN `inWash = true` and WARMTH `false`.
    - `the occasion note carries its name`: with `EngineOccasion(2, "Work/Business")`, the OCCASION note has `occasionName == "Work/Business"`.
    - `an occasion note without a name is dropped`.
  - **In `RecommendationPipelineTest`:** `run returns the relaxed set`. With a dirty only-rain-gear wardrobe on a rainy cold day (reuse the test DB helpers), `run(...).relaxed` contains RAIN and `washWouldKeep` contains RAIN.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*RelaxationNoteTest*" --tests "*RecommendationPipelineTest*" --console=plain -q` should FAIL.
- [ ] **Step 3: Implement.** Update every caller of `run`/`recommend`: the existing pipeline tests, `Scoreboard.kt` (`.combos`) and the ViewModel (`.combos` for now; Task 3 uses the whole result).
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q` (PASS), then `./gradlew :features:recommendations:scoreboard --console=plain`. The scoreboard should PASS with no re-record.
- [ ] **Step 5: Commit.** `feat(recs): the pipeline returns the engine result; relaxation notes model (#147)`

### Task 3: The ViewModel carries the wash choice and the notes

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationUiState.kt`
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationViewModel.kt`
- Test: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/RecommendationViewModelSessionTest.kt` (or a sibling `RecommendationViewModelWashTest.kt` built with the same mocks)

**Interfaces:**
- Consumes: Task 2's `pipeline.recommend(...): EngineResult` and `relaxationNotes(...)`.
- Produces:
  - **States:**
    - `RecommendationUiState.Results(combos, occasionId, weather, notes: List<RelaxationNote> = emptyList(), includeWash: Boolean = false)`;
    - `RecommendationUiState.NoResults(occasionId, weather, includeWash: Boolean = false)`.
  - **Callbacks:**
    - `fun onWeatherConfirmed(weather: WeatherConditions, includeWash: Boolean = false)`;
    - `fun onWeatherSkipped(includeWash: Boolean = false)`.
  - `onRegenerate` reuses the state's `includeWash`.
  - `runEngine(occasionId, weather, includeWash, firstOfSession)` puts `includeWash` on `PipelineRequest`.
  - `fetchAndRun` returns the shown combos plus the notes. Use a private `data class RunOutcome(val combos: List<OutfitCombo>, val notes: List<RelaxationNote>)`.
  - **The notes come from the last engine result of that run.** Every wrap-around retry uses the same kept set, so any of them gives the same notes. They are kept when the AI scorer replaces the page.

- [ ] **Step 1: Write failing tests,** mocking the engine as the session tests do:
  - `the wash choice reaches the pipeline`: `onWeatherConfirmed(weather, includeWash = true)` puts `includeWash == true` on the captured `PipelineRequest`/`EngineInput`.
  - `regenerate keeps the wash choice`: after a confirmed run with `true`, `onRegenerate()` passes `true` again.
  - `a new session starts with the wash off`: after a `true` session, `onGetSuggestionsClicked` → occasion → `onWeatherConfirmed(weather)` passes `false`.
  - `results carry the run's notes`: the engine returns `relaxed = {RAIN}` and `washWouldKeep = {RAIN}`, giving `Results.notes == listOf(RelaxationNote(RAIN, inWash = true))`.
  - `ai picks keep the run's notes`: with AI ready and the scorer returning its own picks, `Results.notes` is unchanged.
  - `skipping the weather keeps the wash choice`: `onWeatherSkipped(includeWash = true)` passes `true`.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*RecommendationViewModel*" --console=plain -q` should FAIL.
- [ ] **Step 3: Implement.** Update the `RecommendationUiState` KDoc (the properties and the "Results → Loading" transition note).
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q`. It should PASS.
- [ ] **Step 5: Commit.** `feat(recs): suggestions carry the wash choice and the relaxation notes (#147)`

### Task 4: The UI: wash switch, note block and needs-a-wash label

**Files:**
- Modify: `features/recommendations/src/commonMain/composeResources/values/strings.xml` (the copy table in Global Constraints)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/ui/WeatherSheet.kt`
- Create: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/ui/RelaxationNotes.kt`
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationScreen.kt` (`ResultsContent` and the sheet callbacks)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/ui/OutfitComboCard.kt`
- Modify: the module's androidMain previews that call these composables, if any.

**Interfaces:**
- Consumes: Task 3's states and callbacks.
- Produces:
  - **`WeatherSheet` callbacks:** `onConfirm: (WeatherConditions, includeWash: Boolean) -> Unit` and `onSkip: (includeWash: Boolean) -> Unit`. The switch is a row labelled `recs_weather_include_wash`, placed below the existing active-conditions rows. Its state is `rememberSaveable` initialised to `false`, so a newly opened sheet starts off.
  - **`@Composable fun RelaxationNotes(notes: List<RelaxationNote>, modifier: Modifier = Modifier)`.**
    - It renders nothing when `notes` is empty. Otherwise it shows a surface-variant card with one `bodySmall` line per note, using theme colours only.
    - Each note maps to its string: `(requirement, inWash)` selects the copy-table name; OCCASION passes `occasionName` as `%1$s`; NOT_TOO_WARM always uses `recs_note_not_too_warm`.
    - The mapping is a `when`, kept in this file as `internal fun RelaxationNote.messageRes(): StringResource`.
  - **`ResultsContent`** shows `RelaxationNotes(state.notes)` above the pager, full width, with 16 dp horizontal padding.
  - **`OutfitComboCard`:** when `combo.items.any { !it.isClean }`, it shows a small label (`recs_needs_wash_label`) above the item name list. Use an `AssistChip`-like non-interactive surface or a `Text` in `labelMedium` with the theme's tertiary colour; no new colours.

- [ ] **Step 1: Add the strings,** exactly as in the copy table.
- [ ] **Step 2: Implement** the switch, the notes composable, the screen wiring and the card label. Add or adjust `@Preview`s in androidMain:
  - a Results preview with two notes;
  - a card preview with a dirty item;
  - the weather sheet with the switch.
- [ ] **Step 3: Run** `./gradlew :features:recommendations:jvmTest :features:recommendations:compileCommonMainKotlinMetadata --console=plain -q`. It should PASS.
- [ ] **Step 4: Device check (debug build).** On the test device:
  - Mark the only rain-ready outerwear and boots as dirty. Request suggestions on a rainy day under 20 °C.
    - The note reads "Your rain-ready items are in the wash. These outfits skip rain gear."
    - No outfit has the dirty items.
  - Turn the switch on and confirm.
    - The note is gone or uses the "other" wording.
    - Outfits with the dirty items show "Needs a quick wash".
    - Regenerate keeps the dirty items available.
  - Restore the items' wash status afterwards.
- [ ] **Step 5: Commit.** `feat(recs): show relaxation notes, the wash switch and the needs-a-wash label (#147)`

### Task 5: Full verification

- [ ] **Step 1: Run** the full verification command from `app-android/CLAUDE.md` ("Full verification before a PR"). It should exit 0. The scoreboard passes against the existing baseline with no re-record.
