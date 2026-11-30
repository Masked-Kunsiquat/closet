# Two-stage engine (PR 2 of #147) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The engine first decides what today requires (stage 1), builds only outfits that meet it, relaxes the least important requirements when nothing does, and ranks what passes by taste (stage 2). This adds a mid-layer, a warmth-accessory slot, and a page of three outfits that really differ.

**Architecture:**
- **Day plan.** A pure `planDay` turns the weather, the requested occasion and what the user owns into a set of active requirements, plus a warmth need in clo.
- **Assembly.** The existing per-core beam assembles outfits under a kept subset of those requirements. It prunes any partial outfit that can no longer meet them.
- **Requirement choice.** A deterministic greedy pass keeps requirements from the most important down, while a page stays possible.
- **Stage 2.** It keeps the taste terms, loses the weather and shoe nudges, and gains mild preferences (warmth fit, season, dirty items, relaxed requirements).
- **Data.** The candidate query stops filtering, so the engine sees every active item with its wash status, occasion IDs and season names.

**Tech Stack:** Kotlin Multiplatform (commonMain engine, pure), Room KMP DAO (core/data), kotlin.test, and the JVM scoreboard (`:features:recommendations:scoreboard`).

**Spec:** `app-android/docs/superpowers/specs/2026-11-28-two-stage-engine-design.md` (§2 and "Resolutions after the builder check"). PR 1 is merged: `EngineItem.warmthLevel` and `rainReady` exist and are filled by `withEffectiveWeather`.

## Global Constraints

**Purity and layout**
- The engine stays pure: no I/O, no clock, no Android. Every new engine type lives in `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/`.

**Independence from the scoreboard**
- Stage 1 never imports scoreboard code, and the scoreboard never imports engine constants. The only exceptions are `TOP_N` and `seasonFor`, which it already uses.
- The app's warmth model (clo values and need table) is its own, and is documented in code as calibrated, not copied from the scoreboard's `warmthNeeded`.

**Stage 1 and stage 2**
- Stage 2 must never resurrect an outfit stage 1 rejected. Every requirement in the kept set is a hard filter, applied before ranking.
- Dirty items are usable only when `EngineInput.includeWash` is true; never otherwise, on any rung.

**Requirements and relaxation**
- Requirement priority, from most to least important: `OCCASION`, `FOOTWEAR`, `WARMTH`, `RAIN`, `NOT_TOO_WARM`. Relaxation keeps requirements greedily in this order and drops those that can't be kept: the least important go first, not the fewest by count. This is a lexicographically preferred relaxation (Junker, QuickXplain, AAAI 2004) (spec resolution 1).
- A requirement is triggered by what the user owns (Active items, clean or dirty), not by what is clean today (resolution 2).
- Occasion applies to core items only: Top, Bottom, OnePiece, and the mid-layer. A core item with no occasion tags matches any occasion (resolution 3).
- The requirement set is chosen against the shown page size `TOP_N` (3), with no exclusion and no jitter. So Regenerate and the AI path's 25 reuse the same set (resolution 6).

**Seeded names and thresholds (exact values)**
- Mid-layer subcategories: `Sweater`, `Cardigan`, `Hoodie`, `Sweatshirt`.
- Base-top subcategories: `T-Shirt`, `Shirt`, `Polo`, `Blouse`, `Tank Top`, `Bodysuit`.
- Warmth-accessory subcategories: `Scarf`, `Hat/Cap`.
- The footwear requirement is off for the seeded occasion `Loungewear`.
- Warmth, not-too-warm and rain use the day's **low**, because people dress for the cold start of the day (Schiavon & Lee 2013 found the 6 a.m. temperature the best predictor of clothing). The mid-layer can come off later; a layer left at home can't be added.
- Rain requires `weather.isRaining` and an effective low below `20.0` °C.
- Heavy items are excluded when the (unadjusted) **high** is at least `22.0` °C.

**Tests and process**
- Backticked test names must not contain commas (`iosCompileCheck` rejects them).
- Commits are signed, with the trailers from the session reminder. Never stage `.claude/settings.json`.
- Run one foreground Gradle invocation at a time.

## Review Focus

1. **A wardrobe with no footwear and no outerwear on a cold rainy day** must still return outfits, relaxed, whenever a core exists. Never return an empty page because a requirement can't be met. Test: Task 5, `cold rain with only tops and bottoms still returns a page`.
2. **Partial weather.** With only one temperature known, it is both the low and the high; with both null there is no warmth, not-too-warm or rain requirement. Test: Task 1, `one known temperature is both low and high` and `no temperatures means no weather requirements`.
3. **Regenerate after exclusion has used up the chosen requirement set** must cycle on that same set, never drop to a looser one. Test: Task 5, `exclusion never changes the kept requirements`.
4. **Wash switch on with a wardrobe that is mostly dirty.** Outfits come back, and an otherwise equal clean outfit ranks first. Test: Task 3, `a dirty item ranks an outfit below its clean twin`.
5. **The mid-layer is only ever placed over a base top,** and is never the core's own top. Test: Task 4, `no mid-layer over a sweater core or a one-piece`.

---

### Task 1: Day plan and warmth model (pure)

**Files:**
- Create: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/DayPlan.kt`
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/EngineModels.kt`
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/DayPlanTest.kt`
- Modify: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/EngineTestFixtures.kt` (new optional params)

**Interfaces:**
- Produces in `EngineModels.kt`:
  - **New `EngineItem` fields** (KDoc each):
    - `isClean: Boolean = true` (wash status is Clean);
    - `occasionIds: Set<Long> = emptySet()` (empty means untagged);
    - `seasonNames: Set<String> = emptySet()` (empty means untagged).
  - **New `EngineInput` fields:**
    - `occasion: EngineOccasion? = null`;
    - `calendarSeason: String? = null`;
    - `includeWash: Boolean = false`.
  - **`data class EngineOccasion(val id: Long, val name: String)`.**
  - Update the `EngineInput.candidates` KDoc: it now holds every Active item; the engine applies wash, occasion and weather itself.
- Produces in `DayPlan.kt`:
  - `enum class Requirement { OCCASION, FOOTWEAR, WARMTH, RAIN, NOT_TOO_WARM }`, declared in priority order (most important first). Its KDoc says that order is the greedy keep order.
  - `data class DayPlan(val active: Set<Requirement>, val occasion: EngineOccasion?, val warmthNeedClo: Double?, val lowC: Double?, val highC: Double?)`, with `companion val NONE = DayPlan(emptySet(), null, null, null, null)`.
  - `object Warmth`:
    - `fun clo(level: WarmthLevel): Double`;
    - `fun outfitClo(items: List<EngineItem>): Double`, the sum of `clo(warmthLevel)`;
    - `fun need(lowC: Double, windy: Boolean): Double`;
    - `const val NOT_TOO_WARM_MARGIN_CLO = 0.45`;
    - `const val HEAVY_EXCLUDED_FROM_C = 22.0`;
    - `const val RAIN_BELOW_LOW_C = 20.0`;
    - `const val WIND_CHILL_C = 3.0`.
  - `object Slots`:
    - `val MID_LAYER_SUBCATEGORIES`;
    - `val BASE_TOP_SUBCATEGORIES`;
    - `val WARMTH_ACCESSORY_SUBCATEGORIES` (the exact names in Global Constraints);
    - `fun isMidLayer(item: EngineItem): Boolean` (Top role and a mid-layer subcategory);
    - `fun isBaseTop(item: EngineItem): Boolean`;
    - `fun isWarmthAccessory(item: EngineItem): Boolean` (Accessory role and a warmth-accessory subcategory).
  - `fun planDay(input: EngineInput): DayPlan`.

**Values (the builder fixes these; each is documented in KDoc as calibrated):**
- **`clo`:** NONE 0.0, LIGHT 0.25, MEDIUM 0.45, WARM 0.75, HEAVY 1.05. The ordering follows ASHRAE garment insulation as cited in `ItemWarmth`.
- **`need`:** `max(0.0, 0.04 * (18.0 - effective))`, where `effective = lowC - (if (windy) WIND_CHILL_C else 0.0)`. That is 0 at 18 °C and above, 0.32 at 10 °C, 0.72 at 0 °C and 1.12 at −10 °C. The KDoc says why this was chosen: a sweater suffices at 10 °C, a coat at 0 °C, and a coat plus sweater at −10 °C. It also cites Schiavon & Lee (2013, the ASHRAE 55 clothing model) as a cross-check: its cold-side slope is about 0.036 clo per °C, measured indoors, so it checks the shape and is not the source.

**`planDay` rules:**
- **Low and high.** `lowC = tempLow ?: tempHigh` and `highC = tempHigh ?: tempLow`; with none known, or `weather == null`, both are null.
- **OCCASION** is active when `input.occasion != null`.
- **FOOTWEAR** is active when some candidate has the Footwear role and `occasion?.name != "Loungewear"`.
- **When `lowC` is non-null:**
  - `warmthNeedClo = need(lowC, windy)`.
  - **NOT_TOO_WARM** is always active.
  - **WARMTH** is active when `warmthNeedClo > 0` and the owned bound reaches it. The owned bound is the largest clo per slot summed over the slots: top, mid-layer, outerwear and warmth accessory. Candidates count whether clean or dirty.
  - **RAIN** is active when `isRaining`, the effective low is below `RAIN_BELOW_LOW_C`, and some candidate with the Outerwear or Footwear role is `rainReady`.

- [ ] **Step 1: Write the failing tests** in `DayPlanTest.kt`. Each one asserts exact values:
  - `need is zero at 18 degrees and above`: `need(18.0, false) == 0.0` and `need(25.0, false) == 0.0`.
  - `need follows the calibrated slope`: `need(10.0, false)` is 0.32 within 1e-9; `need(0.0, false)` is 0.72; `need(-10.0, false)` is 1.12.
  - `wind lowers the effective temperature by three degrees`: `need(10.0, true) == need(7.0, false)`.
  - `clo is strictly ordered by level`: the `WarmthLevel.entries.map(Warmth::clo)` values are strictly increasing, starting at 0.0.
  - `one known temperature is both low and high`: `planDay(engineInput(weather = weather(tempLow = 4.0)))` gives `lowC == 4.0` and `highC == 4.0`, and the same with only `tempHigh = 4.0`.
  - `warmth follows the low, not the mean`: with `tempLow = 2.0`, `tempHigh = 16.0`, no wind, `warmthNeedClo == need(2.0, false)` (0.64).
  - `no temperatures means no weather requirements`: weather with both temperatures null and raining, plus a rain-ready boot, gives `active` with none of WARMTH, NOT_TOO_WARM or RAIN, and `warmthNeedClo == null`.
  - `rain requires owned rain gear`: at 8 °C with rain, with no rain-ready outerwear or footwear, RAIN is not active; adding a dirty (`isClean = false`) rain-ready Raincoat makes it active.
  - `warm rain needs no rain gear`: with a 21 °C low, rain, and rain gear owned, RAIN is not active.
  - `warmth needs an owned way to reach it`: at −10 °C, a wardrobe with only T-shirts and trousers has no WARMTH requirement; adding a Coat (WARM) and a Sweater (MEDIUM) makes WARMTH active.
  - `loungewear needs no shoes`: owned footwear with `occasion = EngineOccasion(9, "Loungewear")` leaves FOOTWEAR inactive, while `EngineOccasion(2, "Casual")` makes it active.
  - `slots classify seeded subcategories`:
    - `isMidLayer` holds for a Top Sweater and not for a Top T-Shirt or an Outerwear item;
    - `isBaseTop` holds for a Top Polo;
    - `isWarmthAccessory` holds for an Accessory Scarf and not for a Watch.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*DayPlanTest*" --console=plain -q` should FAIL because the symbols are unresolved.
- [ ] **Step 3: Implement** the models, `Warmth`, `Slots` and `planDay` as specified. Add `isClean`, `occasionIds`, `seasonNames`, `warmthLevel` and `rainReady` as optional parameters to the `item(...)` fixture, and `occasion`, `calendarSeason` and `includeWash` to `engineInput(...)`.
- [ ] **Step 4: Run the module tests.** `./gradlew :features:recommendations:jvmTest --console=plain -q` should PASS, with nothing else changed.
- [ ] **Step 5: Commit.** `feat(recs): day plan and warmth model for the two-stage engine (#147)`

### Task 2: Candidates carry wash, occasion and season; the engine filters them

**Files:**
- Modify: `core/data/src/commonMain/kotlin/com/closet/core/data/dao/RecommendationDao.kt`. Change `getCandidates`, `CandidateItem`, `ItemOccasionName`, `getItemOccasionNames`, the class KDoc ("Season hard-filter logic" and "Occasion filter" become a note that the engine applies them), and add two new queries.
- Modify: `core/data/src/commonMain/kotlin/com/closet/core/data/repository/RecommendationRepository.kt`
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationPipeline.kt`
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngine.kt` (step 1, the hard filter)
- Test: `core/data/src/jvmTest/kotlin/com/closet/core/data/dao/RecommendationDaoCandidatesTest.kt` (new)
- Test: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/RecommendationPipelineTest.kt`
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngineTest.kt` (`items without seasons cannot form combos if no valid core` is reworded, or removed if it now tests nothing)

**Interfaces:**
- **DAO:**
  - `suspend fun getCandidates(): List<CandidateItem>` returns every `status = 'Active'` item, with no season, occasion or wash filter.
  - `CandidateItem` gains `@ColumnInfo(name = "wash_status") val washStatus: String`.
  - `ItemOccasionName` gains `@ColumnInfo(name = "occasion_id") val occasionId: Long`, selected in `getItemOccasionNames`.
  - New: `data class ItemSeasonName(@ColumnInfo(name = "clothing_item_id") val clothingItemId: Long, @ColumnInfo(name = "season_name") val seasonName: String)` and `suspend fun getItemSeasonNames(itemIds: List<Long>): List<ItemSeasonName>`.
  - New: `@Query("SELECT name FROM occasions WHERE id = :id") suspend fun getOccasionName(id: Long): String?`.
- **Repository:** the same three functions, wrapped in `DataResult` like their neighbours. `getCandidates()` takes no parameters.
- **`PipelineRequest`** gains `val includeWash: Boolean = false` and `val shownPage: Boolean = false`. Task 6 reads `shownPage`.
- **The pipeline fills:**
  - `EngineItem.isClean` (`washStatus == WashStatus.Clean.label`);
  - `occasionIds`;
  - `seasonNames`;
  - `EngineInput.occasion` (from `request.occasionId` plus `getOccasionName`; an unknown ID throws through `unwrapOrThrow`, or `error(...)` when the name is null);
  - `calendarSeason = seasonFor(today.month)`;
  - `includeWash = request.includeWash`.
- **The engine's step 1** replaces `isActiveAndClean`, which is deleted, with `usable(item, input)`. An item is usable when `isClean || includeWash`, and, when `input.occasion != null` and the item's role is Top, Bottom or OnePiece, when `occasionIds` is empty or contains `occasion.id`. This keeps today's occasion behaviour until Task 5 makes it relaxable.

- [ ] **Step 1: Write failing DAO tests** in `RecommendationDaoCandidatesTest`. Model them on `RecommendationDaoCoWearTest`'s setup and use the seeded lookups:
  - `candidates include dirty items with their wash status`;
  - `candidates include items with no season tags`;
  - `candidates exclude inactive items`;
  - `occasion names carry their occasion id`;
  - `season names are returned per item`;
  - `occasion name resolves a seeded id and is null for an unknown one`.
- [ ] **Step 2: Write failing pipeline tests** in `RecommendationPipelineTest`:
  - `a dirty item is not suggested unless the wash is included`: with one dirty Top that is the only Top, `run` returns empty; with `includeWash = true` it returns an outfit containing it.
  - `an untagged core item matches a requested occasion`.
  - `an out-of-season item is a candidate`: a Summer-only Top on a January date can appear.
- [ ] **Step 3: Run and see them fail.** `./gradlew :core:data:jvmTest --tests "*RecommendationDaoCandidatesTest*" --console=plain -q` should FAIL. Then run `:features:recommendations:jvmTest`: the new tests should FAIL.
- [ ] **Step 4: Implement** the DAO, repository, pipeline and engine filter as specified. Callers of the old `getCandidates(calendarSeason, tempLow, tempHigh, occasionId)` are only the pipeline and its tests; update them.
- [ ] **Step 5: Run** `./gradlew :core:data:jvmTest --console=plain -q`, then `./gradlew :features:recommendations:jvmTest --console=plain -q`. Both should PASS.
- [ ] **Step 6: Commit.** `feat(recs): candidates carry wash status, occasions and seasons; the engine filters them (#147)`

### Task 3: Stage 2 score: drop the weather and shoe nudges, add mild preferences

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngine.kt` (`itemScore`, `scoreCombo`, companion constants, class KDoc steps 2 and 7)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/learning/OutfitFeatureExtractor.kt`
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/WeatherFitPrior.kt` (delete `temperatureMultiplier`, `rainMultiplier` and `windMultiplier` once unused, with their tests; the prior stays as the derivation source)
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/StageTwoScoreTest.kt` (new)
- Test: update or delete the obsolete tests in `OutfitRecommendationEngineTest.kt`:
  - the temperature, rain, wind and stacking multiplier tests (lines about 81–252);
  - the cold, warm and layering tests (about 349–445);
  - `cold day with no outer and a complementary pair combines multipliers`.
- Test: update or delete the matching tests in `EngineRankingTest`, `EnginePairScoringTest`, `TasteWeightsScoringTest`, `WeatherFitPriorTest`, `HistoricalStratumBuilderTest` and the learning fixtures that assert the removed terms.

**Interfaces:**
- **`itemScore(item, input)`** is the recency multiplier × the season preference. The season preference is `OUT_OF_SEASON_ITEM = 0.90`, applied when `input.calendarSeason != null`, `item.seasonNames` is non-empty, and it contains neither `calendarSeason` nor `"All Season"`. It stays `internal`, because the ViewModel's AI hints use it.
- **`scoreCombo`** has the new signature `internal fun scoreCombo(items: List<EngineItem>, itemScores: Map<Long, Double>, context: StageTwoContext, coWear: CoWearStats, itemNeighbors: Map<Long, List<ItemNeighbor>> = emptyMap(), subcategoryCoWear: CoWearStats = CoWearStats.EMPTY, tasteWeights: TasteWeights = TasteWeights.DEFAULT): Double`.
- **`internal data class StageTwoContext`:**
  - `warmthNeedClo: Double?` (null means no warmth term);
  - `relaxedFootwearPreferred: Boolean` (FOOTWEAR active but relaxed, and some usable footwear exists);
  - `relaxedRainPreferred: Boolean` (the same for RAIN);
  - `companion val NEUTRAL = StageTwoContext(null, false, false)`.
- **The outfit score** is `meanItem × taste blend (unchanged) × warmthFit × relaxedTerms × dirtyTerm`:
  - **`warmthFit`** is `exp(-SHORTFALL_PER_CLO * max(0, need - clo) - OVERSHOOT_PER_CLO * max(0, clo - need))`, with `SHORTFALL_PER_CLO = 2.0` and `OVERSHOOT_PER_CLO = 0.2`. It is 1.0 when `warmthNeedClo == null`. `clo` is `Warmth.outfitClo(items)`.
  - **`relaxedTerms`:** `RELAXED_PREFERENCE = 0.85` when `relaxedFootwearPreferred` and the outfit has no Footwear-role item, and again when `relaxedRainPreferred` and the outfit has no rain-ready Outerwear or Footwear item.
  - **`dirtyTerm`:** `DIRTY_OUTFIT = 0.80` when any item is not clean.
- **Removed:**
  - `MULTIPLIER_NO_FOOTWEAR`, `MULTIPLIER_COLD_NO_OUTER`, `MULTIPLIER_WARM_WITH_OUTER`, `COLD_THRESHOLD_C`, `WARM_THRESHOLD_C`;
  - the per-item temperature, rain and wind multipliers and their constants;
  - every use of `warmthLayer` in the engine. The field stays on `EngineItem`, and its KDoc says that only the AI prompt uses it.
- **`OutfitFeatureExtractor.extract`** takes `context: StageTwoContext` in place of `weather` and `hasFootwearInPool`. `IDX_LAYERING` becomes `ln(warmthFit)` and `IDX_FOOTWEAR` becomes `ln(relaxedTerms)`. Update the KDoc, `TasteWeights`' feature documentation, and `HistoricalStratumBuilder`'s call, which passes `StageTwoContext(warmthNeedClo = need for that log's weather, false, false)`. `LEARNED_TASTE_ENABLED` stays false.
- **Until Task 5,** `assemble` passes a `StageTwoContext` with `warmthNeedClo = planDay(input).warmthNeedClo` and both flags false.

- [ ] **Step 1: Write failing tests** in `StageTwoScoreTest`:
  - `a shoe-less outfit is not penalised on a strict rung`: equal outfits with and without shoes, `StageTwoContext.NEUTRAL`, give equal scores.
  - `relaxed footwear prefers shoes`: with `relaxedFootwearPreferred = true`, the shoe-less score is 0.85 times the other.
  - `warmth fit penalises shortfall more than overshoot`: with `need = 0.45`, a T-shirt outfit (clo 0) scores `exp(-0.9)` relative and a coat outfit (0.75) scores `exp(-0.06)`.
  - `out-of-season items score 0.9 and untagged items are neutral`.
  - `a dirty item ranks an outfit below its clean twin`: the ratio is 0.80.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*StageTwoScoreTest*" --console=plain -q` should FAIL.
- [ ] **Step 3: Implement,** then delete or rewrite the obsolete tests listed above. Rewrite one only when it still pins live behaviour; for example, a layering test becomes a warmth-fit test.
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q`. It should PASS, including `EnginePerformanceTest`.
- [ ] **Step 5: Commit.** `refactor(recs): stage 2 keeps taste and mild preferences; weather nudges retire (#147)`

### Task 4: Mid-layer and warmth-accessory slots, and requirements enforced in assembly

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngine.kt` (`assemble`, class KDoc steps 3–6)
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/EngineRequirementsTest.kt` (new)
- Test: `EngineBeamTest.kt` (calls `assemble`; add the new default parameters)

**Interfaces:**
- **Signature:** `internal fun assemble(input: EngineInput, topN: Int, exclude: Set<Set<Long>>, random: Random?, coreBeam: Int, beamPerCore: Int, plan: DayPlan = DayPlan.NONE, kept: Set<Requirement> = emptySet(), context: StageTwoContext = StageTwoContext.NEUTRAL): List<OutfitCombo>`.
- **Slot order:**
  1. mid-layer;
  2. outerwear;
  3. footwear;
  4. warmth accessory;
  5. accessory.
- **What each slot offers:**
  - **Mid-layer:** offered only to partials whose core top is a base top. Its options are the usable Top-role items with `Slots.isMidLayer`, excluding the core top.
  - **Warmth accessory:** offered only when `plan.warmthNeedClo > 0`.
  - **General accessory:** excludes warmth accessories.
  - Roles with no options are skipped, as today.
- **The mid-layer is a core item.** `OutfitCombo.core()` and `excludedCores` must count it, because the occasion filter applies to it; `CORE_ROLES` is unchanged, since it is a Top.
- **Hard requirements, per kept set:**
  - **OCCASION** filters core-role and mid-layer options; Task 2's unconditional occasion filter moves here.
  - **FOOTWEAR** removes the "none" option from the footwear slot.
  - **RAIN:** a partial past the footwear slot must contain a rain-ready Outerwear or Footwear item.
  - **WARMTH:** a partial or core is dropped when its `outfitClo` plus the largest clo still addable from its remaining slots is below `plan.warmthNeedClo`.
  - **NOT_TOO_WARM:** a partial or core is dropped when `outfitClo > need + NOT_TOO_WARM_MARGIN_CLO`, and HEAVY items are dropped from every slot when `highC >= HEAVY_EXCLUDED_FROM_C`.
- **When pruning happens:** before each `select`, so infeasible partials never take a beam place.
- **The same guarantee at the end:** every complete outfit meets every kept requirement. Also assert this in a test-only helper `meetsAll(items, plan, kept)`, which is `internal` in the engine.

- [ ] **Step 1: Write failing tests** in `EngineRequirementsTest`:
  - `a sweater can layer over a shirt`: at 5 °C (need 0.52), with Shirt, Sweater, Trousers and a LIGHT Jacket, and `kept = setOf(WARMTH)`, some result contains both the Shirt and the Sweater.
  - `no mid-layer over a sweater core or a one-piece`.
  - `kept warmth never returns an outfit below the need`: every result satisfies `Warmth.outfitClo(items) >= need`.
  - `kept footwear always includes shoes`.
  - `kept rain always includes rain gear`.
  - `not too warm drops a coat on a hot day`: at 26 °C, no result contains a HEAVY item or exceeds need + 0.45.
  - `a scarf is offered only when warmth is needed and never as the general accessory`.
  - `occasion applies to the mid-layer but not to outerwear`.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*EngineRequirementsTest*" --console=plain -q` should FAIL.
- [ ] **Step 3: Implement.** Until Task 5, `recommend` calls `assemble` with `plan = planDay(input)`, `kept = plan.active` and `context = StageTwoContext(plan.warmthNeedClo, false, false)`, so Task 3's warmth fit is kept. This is temporary and may return fewer outfits.
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q`. It should PASS.
- [ ] **Step 5: Commit.** `feat(recs): mid-layer and warmth-accessory slots; assembly enforces the day's requirements (#147)`

### Task 5: Relaxation ladder and the engine result

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngine.kt` (`recommend`, new `recommendDetailed`, class KDoc)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/EngineModels.kt` (`EngineResult`)
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/EngineRelaxationTest.kt` (new)

**Interfaces:**
- `data class EngineResult(val combos: List<OutfitCombo>, val relaxed: Set<Requirement>)`. `relaxed` is the active requirements that were not kept; PR 3 turns them into note lines.
- `fun recommendDetailed(input: EngineInput, topN: Int = TOP_N, exclude: Set<Set<Long>> = emptySet(), jitter: Random? = null, shownPage: Boolean = false): EngineResult`.
- `fun recommend(...same params...): List<OutfitCombo> = recommendDetailed(...).combos`, so existing callers compile.

**Choosing `kept` (deterministic, spec resolution 1):**
1. `plan = planDay(input)`.
2. `floor = min(TOP_N, assemble(plan, kept = emptySet(), random = null, exclude = emptySet(), default beams).size)`.
3. Go through `Requirement.entries` in declared order, skipping the inactive ones. Keep each requirement if `assemble(plan, kept = kept + it, ...)` (random null, no exclude, default beams) returns at least `floor` outfits.
4. `relaxed = plan.active - kept`.
5. Then the existing widening loop runs with the real `exclude`, `jitter`, `topN` and `kept`.

The `StageTwoContext` is:
- `warmthNeedClo = plan.warmthNeedClo`;
- `relaxedFootwearPreferred` is true when FOOTWEAR is in `relaxed` and some usable footwear exists;
- `relaxedRainPreferred` follows the same rule for RAIN and rain-ready gear.

- [ ] **Step 1: Write failing tests** in `EngineRelaxationTest`:
  - `nothing is relaxed when the page can be filled`: `relaxed` is empty.
  - `only occasion is relaxed when only occasion blocks`: no core matches Work, but shoes, a coat and rain gear exist at 2 °C in the rain. `relaxed == setOf(OCCASION)`, and every combo still has shoes, rain gear and clo at or above the need.
  - `rain is relaxed before warmth`: the only rain gear is a LIGHT raincoat, and warmth needs a WARM coat with no mid-layer. `relaxed == setOf(RAIN)`, and the combos meet warmth.
  - `cold rain with only tops and bottoms still returns a page`: at least one combo comes back, and `relaxed` includes nothing that wasn't active.
  - `a relaxed warmth still prefers the warmest available`: at −10 °C, with only a Sweater and a T-shirt core over one bottom, the first combo contains the Sweater.
  - `exclusion never changes the kept requirements`: run `recommendDetailed` with `exclude` set to every combo key of a first call. The second call's `relaxed` equals the first's, and every result meets the kept requirements (use `meetsAll`), or the list is empty.
  - `dirty rain gear relaxes rain without the wash switch`: the only rain-ready item is dirty, so `relaxed` contains RAIN and no combo contains the dirty item.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*EngineRelaxationTest*" --console=plain -q` should FAIL.
- [ ] **Step 3: Implement** as specified.
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q`. It should PASS. `EnginePerformanceTest` must stay under 1 second. If it doesn't, cap the feasibility passes at default beams (no widening) before any other change, and record what was done in the task report.
- [ ] **Step 5: Commit.** `feat(recs): relax the least important requirements when the page can't be filled (#147)`

### Task 6: Page diversity, and the callers ask for the shown page

**Files:**
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/engine/OutfitRecommendationEngine.kt` (`selectDiverse` gains the item-level pass)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationPipeline.kt` (`recommend` passes `shownPage`)
- Modify: `features/recommendations/src/commonMain/kotlin/com/closet/features/recommendations/RecommendationViewModel.kt` (`shownPage = !aiReady`; the AI-failure fallback picks its page with `pickShownPage`)
- Modify: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/scoreboard/Scoreboard.kt` (the `PAGE_SIZE` request sets `shownPage = true`; the hit@10 request doesn't)
- Test: `features/recommendations/src/commonTest/kotlin/com/closet/features/recommendations/engine/PageDiversityTest.kt` (new)
- Test: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/RecommendationViewModelSessionTest.kt` (only if it breaks)

**Interfaces:**
- `internal fun OutfitCombo.differsFrom(other: OutfitCombo): Boolean` is true when `max(|A − B|, |B − A|) >= 2`, where A and B are item-ID sets. This is a standalone definition in the engine, not imported.
- `companion internal fun pickShownPage(sorted: List<OutfitCombo>, topN: Int, shownCores: Set<Set<Long>> = emptySet()): List<OutfitCombo>` takes greedily in three passes:
  1. a new core that `differsFrom` every pick;
  2. any combo that `differsFrom` every pick;
  3. the best remaining.
- With `shownPage = true`, `assemble` ends with `pickShownPage`. Otherwise it ends with today's `selectDiverse` (core diversity), unchanged.

- [ ] **Step 1: Write failing tests** in `PageDiversityTest`:
  - `a one-item swap is not a different outfit`: two combos sharing all but one item are not `differsFrom`.
  - `the shown page prefers outfits that differ in two items`: the sorted input is A, A' (A with only the shoes swapped), B (two items differ). The page is `[A, B, A']` for topN 3.
  - `the page still fills when everything is similar`: three one-swap variants all return.
  - `topN 10 keeps core diversity only`: `recommend(..., topN = 10, shownPage = false)` orders exactly as before this task, checked against a fixed fixture.
- [ ] **Step 2: Run and see them fail.** `./gradlew :features:recommendations:jvmTest --tests "*PageDiversityTest*" --console=plain -q` should FAIL.
- [ ] **Step 3: Implement,** and wire `shownPage` through the pipeline, the ViewModel and the scoreboard's page call.
- [ ] **Step 4: Run** `./gradlew :features:recommendations:jvmTest --console=plain -q`. It should PASS.
- [ ] **Step 5: Commit.** `feat(recs): the shown page holds outfits that differ in at least two items (#147)`

### Task 7: Scoreboard before and after, re-record the baseline, full verification

**Files:**
- Modify: `features/recommendations/src/jvmTest/kotlin/com/closet/features/recommendations/scoreboard/Baseline.kt` (new numbers, the date and the engine commit in the KDoc)
- Create: `docs/superpowers/plans/2026-11-30-two-stage-engine-scoreboard.md` (the before and after table, which goes into the PR body)

- [ ] **Step 1: Run** `./gradlew :features:recommendations:scoreboard --console=plain`. It is expected to FAIL on BaselineTest with regressions and improvements listed. Read the report under `features/recommendations/build/reports/scoreboard/`.
- [ ] **Step 2: Write the before and after table,** per persona, for:
  - hit@10;
  - no-result days;
  - `layeredCoreDays`;
  - every check's fail rate.
- [ ] **Step 3: Check the gate.** WARM_ENOUGH, RAIN_READY and THREE_DIFFER must each improve for at least four of the five personas. If they don't, stop and report to the controller with the table: the owner decides, and a re-record does not happen silently. Any other metric that got worse is listed under "Regressions for the owner to accept", each with one line on why.
- [ ] **Step 4: Re-record** `Baseline.byPersona` from the report, then run `./gradlew :features:recommendations:scoreboard --console=plain`. It should PASS.
- [ ] **Step 5: Run the full verification command** from `app-android/CLAUDE.md` ("Full verification before a PR"). It should exit 0.
- [ ] **Step 6: Commit.** `test(scoreboard): re-record the baseline for the two-stage engine (#147)`
