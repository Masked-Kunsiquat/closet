package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/**
 * Pure outfit recommendation engine — no Android, no coroutines, no Room.
 *
 * Registered as a Koin `single` in `recommendationsModule`, so there is exactly one
 * instance for the app's lifetime. It remains fully unit-testable without DI — just call
 * the constructor directly in tests.
 *
 * Takes pre-fetched data as [EngineInput] and returns the top-N ranked [OutfitCombo]s
 * (or fewer if the wardrobe cannot form that many valid combos). The page size defaults to
 * [TOP_N]; the ViewModel asks for 25 when AI curation is on.
 *
 * ### Pipeline (engine v2, #96: a per-core stochastic beam)
 * 0. Relaxation (#147) — [planDay] gives the day's active [Requirement]s. The floor is how many
 *    outfits a [TOP_N] page gets with none kept; then, in priority order (OCCASION, FOOTWEAR,
 *    WARMTH, RAIN, NOT_TOO_WARM), each is kept when the page still reaches the floor with it
 *    added. Those passes run at the base beams with no exclusion and no jitter, so the kept set
 *    is the same for Regenerate and for a larger page. The rest are relaxed
 *    ([EngineResult.relaxed]) and become mild preferences in step 7.
 * 1. Hard filter — wash status (dirty items only with [EngineInput.includeWash]; [usable]),
 *    no open footwear (sandals, slippers) when the low is below
 *    [Warmth.OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C], then the item-level part of the kept requirements ([Requirement]): under OCCASION a core
 *    item (Top, Bottom, OnePiece, so also the mid-layer) must be tagged for the occasion or be
 *    untagged; under NOT_TOO_WARM no HEAVY item when the high is at least
 *    [Warmth.HEAVY_EXCLUDED_FROM_C].
 * 2. Per-item scoring — wear recency (only when [EngineInput.today] is set: worn ≤ 3 days ago
 *    × 0.90, ≥ 30 days ago × 1.05) × the season preference (× [OUT_OF_SEASON_ITEM] for an item
 *    tagged only for other seasons than [EngineInput.calendarSeason]; untagged items are neutral).
 *    Weather is not an item score: it is the day's warmth need, judged per outfit (step 7).
 * 3. Candidates — group by outfit role, order each role by item score (items already shown
 *    this session after unshown ones) and drop near-identical items: one per (color +
 *    subcategory + warmth + rain-readiness) within a role. There is no per-role cap.
 * 4. Cores — every Top × Bottom pair and every OnePiece, each scored with the outfit formula
 *    (step 7) on its own items, without the situational terms still undecided (below). Cores
 *    that cannot meet the kept requirements whatever the slots add are dropped, then
 *    [selectTopK] picks [CORE_BEAM] of them; cores of already-shown (excluded) combos rank
 *    after unshown ones.
 * 5. Per-core extension — each picked core goes separately through the optional slots in the
 *    order mid-layer → outerwear → footwear → warmth accessory → accessory, skipping slots with
 *    no candidates. Every slot offers "none" plus its candidates: the mid-layer
 *    ([Slots.isMidLayer] Tops) only over a base top ([Slots.isBaseTop]), and it is not part of
 *    the outfit's core (diversity and exclusion key on the base core); the warmth accessory
 *    ([Slots.isWarmthAccessory]) only when the day needs warmth, and then the general accessory
 *    is never one (otherwise a scarf or hat is an ordinary accessory); under FOOTWEAR the
 *    footwear slot has no "none". Before each selection, partials that can no longer meet the
 *    kept requirements are dropped (no shoes or rain gear left to add, insulation that cannot
 *    reach the need with the warmest remaining options, or already over need +
 *    [Warmth.NOT_TOO_WARM_MARGIN_CLO]), so every complete outfit meets every kept requirement
 *    ([meetsAll]). Each partial is scored with the outfit formula on the items chosen so far,
 *    and [selectTopK] keeps [BEAM_PER_CORE] partials per core after each slot. The warmth fit
 *    applies once every remaining slot whose options can add insulation (shoes and accessories
 *    included) is decided, each relaxed term once its slots are, so a complete outfit gets exactly
 *    the full formula.
 *    Holding the beam per core keeps one dominant core from crowding the others out.
 * 6. Exclusion inside the search — at the last non-empty slot (or on the cores themselves
 *    when there is no optional slot), outfits whose [key] is in `exclude` (already shown this
 *    session) are dropped *before* the selection, so shown outfits never take a beam place.
 * 7. Outfit-level score — `meanItem × [W·H + (1 − W)·R] × warmthFit × relaxedTerms × dirtyTerm`:
 *    - `R`, the taste rules: color harmony ([ColorHarmony]: each item is judged by its
 *      harmony color, the largest-share tag that neither wears as neutral nor falls below
 *      [ColorHarmony.C_FLOOR] chroma, read from the measured hex; over pairs of such items, the
 *      share-weighted geometric mean of the hue band on the painter's wheel — analogous ≤ 60°
 *      or complementary ≥ 150° × 1.05, else 1.0 — with same-family pairs using
 *      max(familyRule, hueTerm) so same-family cohesion keeps its bonus) × pattern
 *      mixing × the geometric mean over all item pairs of the formality term (× 0.85 when the
 *      two levels differ by 2 or more, 1.0 when either is unknown).
 *    - `H`, the habit: the geometric mean over all item pairs of the co-wear lift
 *      `clamp((c + 1) / (E + 1), 0.7, 1.3)`, `c` the weighted co-wear count and
 *      `E = nA·nB / N` its chance expectation ([EngineInput.coWear]). When direct wear evidence
 *      is sparse (n < 5.0), two-level backoff generalizes history:
 *      Level 1: cosine nearest neighbors (from 384-dim ONNX embeddings) contribute similarity-weighted
 *      lift discounted by [ALPHA_NEIGHBORS] (0.6).
 *      Level 2: aggregate subcategory-pair co-wears across the wardrobe contribute coarse baseline lift
 *      discounted by [BETA_SUBCATEGORY] (0.25).
 *    - `W`, the mean over all item pairs of `min(0.7, n / (n + 5))`, `n = max(c, E)` (or `n_eff`
 *      under backoff). With no history `W = 0` and the score equals the rules-only score exactly;
 *      with heavy history habit can outvote the rules, which keep at least 30%.
 *    - Mild preferences, outside the blend ([StageTwoContext]): the warmth fit
 *      `exp(−2.0·shortfall − 0.2·overshoot)` of the outfit's clo against the day's need (1.0 with
 *      no temperature); × [RELAXED_PREFERENCE] per relaxed footwear or rain requirement the
 *      outfit does not meet; × [DIRTY_OUTFIT] when any item is not clean.
 * 8. Final pick — [selectTopK] orders all complete outfits; then diversity: take outfits
 *    greedily, skipping any whose core (Top + Bottom, a mid-layer over a base top not counting,
 *    or OnePiece) is already picked or was in an excluded combo, and fill the remaining slots
 *    from the skipped ones in order. The page the user sees is picked by [pickShownPage]
 *    instead (outfits that differ in at least two items).
 * 9. Widening — when exclusion leaves fewer than `topN`, [CORE_BEAM] and [BEAM_PER_CORE]
 *    double, up to [MAX_WIDENED_CORE_BEAM] and [MAX_WIDENED_BEAM_PER_CORE].
 *
 * **Selection.** With no `jitter` [Random], every "select" is a strict top-k by score, ties
 * broken by the oldest last-worn date (then build order), so the result is deterministic.
 * With one, it is seeded Gumbel-top-k at [TEMPERATURE]: sampling without replacement in
 * proportion to `score^(1/T)`, so runner-ups get a chance and weak outfits almost never do.
 * [OutfitCombo.score] is always the un-noised outfit score.
 */
class OutfitRecommendationEngine private constructor(
    /** False only in the scoreboard's sensitivity check (#148): colour harmony is then × 1.0. */
    private val colorHarmonyEnabled: Boolean,
) {

    /** The production engine; colour harmony is always on. */
    constructor() : this(colorHarmonyEnabled = true)

    companion object {
        /**
         * Tests only: an engine with colour harmony on (exactly the production engine) or off (× 1.0).
         * A factory rather than a second visible constructor, so `singleOf(::OutfitRecommendationEngine)`
         * keeps one constructor to resolve.
         */
        internal fun withColorHarmony(enabled: Boolean): OutfitRecommendationEngine =
            OutfitRecommendationEngine(colorHarmonyEnabled = enabled)

        // --- Stage 2 mild preferences (two-stage engine, #147) ---
        /** Per-item multiplier for an item tagged only for other seasons than today's. */
        internal const val OUT_OF_SEASON_ITEM = 0.90
        /** Warmth fit: the log-penalty per clo short of the day's need. */
        internal const val SHORTFALL_PER_CLO = 2.0
        /** Warmth fit: the log-penalty per clo over the day's need (milder than a shortfall). */
        internal const val OVERSHOOT_PER_CLO = 0.2
        /** Applied once per relaxed requirement the outfit could still have met but does not. */
        internal const val RELAXED_PREFERENCE = 0.85
        /** Applied to an outfit with any item that is not clean (only reachable with the wash included). */
        internal const val DIRTY_OUTFIT = 0.80
        /** The completion of no slots: adds nothing ([Completions]). */
        private val NO_COMPLETION = intArrayOf(0)
        /** A season tag that matches every calendar season. */
        private const val ALL_SEASON = "All Season"

        // --- Color harmony ---
        internal const val BONUS_SAME_FAMILY = 0.10
        internal const val BONUS_EARTH_WARM = 0.05
        internal const val MULTIPLIER_BRIGHT_BRIGHT = 0.70
        internal const val MULTIPLIER_WARM_COOL = 0.85

        // --- Pattern mixing ---
        internal const val BONUS_ONE_PATTERNED = 0.10
        internal const val MULTIPLIER_MULTI_PATTERNED = 0.75

        // --- Pair scoring (engine v2, #96; used by PairScorer) ---
        /** Shrinkage: a pair's history weight is `n / (n + K)`. */
        internal const val K = 5.0
        /** Cap on a pair's history weight, so the taste rules always keep 30%. */
        internal const val W_MAX = 0.7
        /** Bounds of a pair's history lift. */
        internal const val PAIR_MIN = 0.7
        internal const val PAIR_MAX = 1.3
        /** Applied per item pair whose formality levels differ by 2 or more. */
        internal const val FORMALITY_GAP_PENALTY = 0.85

        // --- History generalization / embedding backoff (engine v2, Delivery 3, #96) ---
        /** Discount factor for Level 1 neighbor co-wear evidence. */
        internal const val ALPHA_NEIGHBORS = 0.6
        /** Discount factor for Level 2 subcategory co-wear evidence. */
        internal const val BETA_SUBCATEGORY = 0.25
        /** Minimum cosine similarity for an item to count as a neighbor. */
        internal const val MIN_NEIGHBOR_SIMILARITY = 0.75
        /** Maximum number of nearest neighbors per item. */
        internal const val TOP_K_NEIGHBORS = 5

        // --- Wear recency ---
        private const val RECENT_WEAR_DAYS = 3
        private const val STALE_WEAR_DAYS = 30
        private const val MULTIPLIER_WORN_RECENTLY = 0.90
        private const val BONUS_NOT_WORN_LATELY = 1.05

        // --- Sparse data guard ---
        internal const val MIN_LOGS_FOR_SIGNAL = 5

        // --- Top N result (the default page size; the ViewModel shows this many) ---
        internal const val TOP_N = 3

        // --- Beam assembly (engine v2, #96) ---
        /** Cores picked for extension. */
        internal const val CORE_BEAM = 30
        /** Partial outfits kept per core after each optional slot. */
        internal const val BEAM_PER_CORE = 4
        /**
         * Gumbel-top-k temperature: selection weight ∝ `score^(1/T)`, so at 0.01 a 1% better
         * outfit is ~2.7× likelier and a 10% better one ~20,000× — near-ties rotate between
         * runs, clear winners stay. Tuned down from the spec's starting 0.15 by the session
         * tests (echo-chamber guard, 1,000s of seeds): at 0.15 a co-worn pair 21% above the
         * rest led the first page only ~34% of the time and missed it ~24%, and an unseeded
         * Regenerate skipped every core without the dominant items ~6% of the time at 0.05 and
         * ~0.2% at 0.02; at 0.01, 0 of 120,000.
         */
        internal const val TEMPERATURE = 0.01
        /** Bounds for the beams when exclusion leaves fewer than a page (each step doubles). */
        internal const val MAX_WIDENED_CORE_BEAM = 120
        internal const val MAX_WIDENED_BEAM_PER_CORE = 12

        // --- Outfit roles ---
        internal const val ROLE_TOP = "Top"
        internal const val ROLE_BOTTOM = "Bottom"
        internal const val ROLE_ONEPIECE = "OnePiece"
        internal const val ROLE_OUTERWEAR = "Outerwear"
        internal const val ROLE_FOOTWEAR = "Footwear"
        internal const val ROLE_ACCESSORY = "Accessory"
        internal val CORE_ROLES = setOf(ROLE_TOP, ROLE_BOTTOM, ROLE_ONEPIECE)

        // --- Color families ---
        internal const val FAMILY_NEUTRAL = "Neutral"
        internal const val FAMILY_EARTH = "Earth"
        internal const val FAMILY_COOL = "Cool"
        internal const val FAMILY_WARM = "Warm"
        internal const val FAMILY_BRIGHT = "Bright"

        // Sentinel for "never worn" tie-breaking — sorts before any real date.
        private const val NEVER_WORN_SENTINEL = ""

        /**
         * The page the user sees: greedily takes from [sorted] (best first) up to [topN] combos,
         * in three passes over what is left:
         * 1. a combo with a new core (not picked, not in [shownCores]) that [differsFrom] every pick;
         * 2. any combo that [differsFrom] every pick;
         * 3. the best remaining, so the page still fills when everything is similar.
         */
        internal fun pickShownPage(
            sorted: List<OutfitCombo>,
            topN: Int,
            shownCores: Set<Set<Long>> = emptySet(),
        ): List<OutfitCombo> {
            val picked = mutableListOf<OutfitCombo>()
            val remaining = sorted.toMutableList()
            fun pass(accept: (OutfitCombo) -> Boolean) {
                val iterator = remaining.iterator()
                while (picked.size < topN && iterator.hasNext()) {
                    val combo = iterator.next()
                    if (accept(combo)) {
                        picked.add(combo)
                        iterator.remove()
                    }
                }
            }
            val seenCores = shownCores.toMutableSet()
            pass { combo ->
                combo.core() !in seenCores && picked.all { combo.differsFrom(it) } && seenCores.add(combo.core())
            }
            pass { combo -> picked.all { combo.differsFrom(it) } }
            pass { true }
            return picked
        }
    }

    // -------------------------------------------------------------------------
    // Public entry point
    // -------------------------------------------------------------------------

    /**
     * Run the full recommendation pipeline and return the top-N combos: the
     * [recommendDetailed] combos, without the relaxed requirements.
     */
    fun recommend(
        input: EngineInput,
        topN: Int = TOP_N,
        exclude: Set<Set<Long>> = emptySet(),
        jitter: Random? = null,
        shownPage: Boolean = false,
    ): List<OutfitCombo> = recommendDetailed(input, topN, exclude, jitter, shownPage).combos

    /**
     * Run the full recommendation pipeline: choose the requirements to keep ([keptRequirements]),
     * then assemble the top-N combos under them.
     *
     * @param input     Pre-fetched engine input (no I/O performed inside this call).
     * @param topN      Maximum number of combos to return. Defaults to [TOP_N] (3).
     *                  Pass a larger value (e.g. 25) when AI is enabled so the
     *                  coherence scorer has a wider pool to curate from.
     * @param exclude   Combo keys ([OutfitCombo.key]) never to return — the combos already shown
     *                  in the current session. Empty by default. When it leaves fewer than [topN]
     *                  outfits, the beams widen (bounded) before giving up. It never changes the
     *                  kept requirements.
     * @param jitter    Optional randomness for every selection step: seeded Gumbel-top-k at
     *                  [TEMPERATURE] (see the class KDoc). [OutfitCombo.score] keeps the un-noised
     *                  value. Null (default) gives the deterministic strict top-k.
     * @param shownPage True when the combos are the page the user sees: the page is then picked
     *                  by [pickShownPage] (outfits that differ in at least two items). False
     *                  (default) for a pool, which prefers distinct cores only.
     * @return Up to [topN] [OutfitCombo]s, best first, the active requirements that were
     *         relaxed, and which of those letting the wash in would have kept
     *         ([EngineResult.washWouldKeep]). With [shownPage] the combos prefer distinct cores and every two of them
     *         differ in at least two items where the pool allows; otherwise they prefer distinct
     *         cores only. The combos are empty if the wardrobe cannot form any
     *         valid, non-excluded outfit within the widened beams.
     */
    fun recommendDetailed(
        input: EngineInput,
        topN: Int = TOP_N,
        exclude: Set<Set<Long>> = emptySet(),
        jitter: Random? = null,
        shownPage: Boolean = false,
    ): EngineResult {
        require(topN >= 0) { "topN must be >= 0, was $topN" }
        var coreBeam = CORE_BEAM
        var beamPerCore = BEAM_PER_CORE
        val plan = planDay(input)
        val floor = if (plan.active.isEmpty()) 0 else feasiblePageSize(input, plan, emptySet())
        val kept = keptRequirements(input, plan, floor)
        val relaxed = plan.active - kept
        // The plan depends on what is owned, not on what is clean (resolution 2), so the same plan
        // and floor tell whether letting the wash in would have kept each relaxed requirement.
        // A requirement is blamed on the wash only when a dirty item that meets it exists: the note
        // says "your rain-ready items are in the wash", which must not be said of clean rain gear
        // that only needed some other washed item to fit the day.
        val washWouldKeep = if (input.includeWash || relaxed.isEmpty()) {
            emptySet()
        } else {
            (relaxed intersect keptRequirements(input.copy(includeWash = true), plan, floor))
                .filterTo(mutableSetOf()) { requirement ->
                    input.candidates.any { !it.isClean && meetsInTheWash(it, requirement, plan) }
                }
        }
        val context = StageTwoContext(
            warmthNeedClo = plan.warmthNeedClo,
            relaxedFootwearPreferred = Requirement.FOOTWEAR in relaxed &&
                anyUsable(input) { it.outfitRole == ROLE_FOOTWEAR && !isOpenOnColdDay(it, plan) },
            relaxedRainPreferred = Requirement.RAIN in relaxed && anyUsable(input) { it.isRainGear() },
        )
        fun assembleAtBeams() =
            assemble(input, topN, exclude, jitter, coreBeam, beamPerCore, plan, kept, context, shownPage)
        var result = assembleAtBeams()
        // Widening: expands the beams if the result is short of topN (e.g. from exclusions or high topN).
        while (
            result.size < topN &&
            (coreBeam < MAX_WIDENED_CORE_BEAM || beamPerCore < MAX_WIDENED_BEAM_PER_CORE)
        ) {
            coreBeam = minOf(coreBeam * 2, MAX_WIDENED_CORE_BEAM)
            beamPerCore = minOf(beamPerCore * 2, MAX_WIDENED_BEAM_PER_CORE)
            result = assembleAtBeams()
        }
        return EngineResult(result, relaxed, washWouldKeep)
    }

    /**
     * The requirements to keep for the day [plan] (spec resolution 1): the floor is how many
     * outfits a page of [TOP_N] gets with nothing kept; then, through [Requirement.entries] in
     * priority order, each active requirement is kept when the page still gets at least the floor
     * with it added to those already kept. So the least important requirements are relaxed first.
     * Every pass runs at the default beams, with no exclusion and no jitter, so Regenerate and a
     * larger page reuse the same set. [floor] is passed in so the wash check
     * ([EngineResult.washWouldKeep]) measures against the same page size.
     */
    private fun keptRequirements(input: EngineInput, plan: DayPlan, floor: Int): Set<Requirement> {
        if (plan.active.isEmpty()) return emptySet()
        if (floor == 0) return plan.active
        val kept = mutableSetOf<Requirement>()
        for (requirement in Requirement.entries) {
            if (requirement !in plan.active) continue
            if (feasiblePageSize(input, plan, kept + requirement) >= floor) kept += requirement
        }
        return kept
    }

    /**
     * The size of a [TOP_N] page under [kept], at the default beams with no exclusion and no
     * jitter: exactly `assemble(...).size`. With no exclusion every picked core extends to at
     * least one complete outfit (the partials are pruned with an exact feasibility check), and the
     * page fills from every complete outfit, so [TOP_N] feasible cores (at most [CORE_BEAM]) fill
     * it without running the extension. The shown page has the same size ([pickShownPage] fills
     * from every complete outfit too), so the passes run without it. Internal for its equivalence
     * test.
     */
    internal fun feasiblePageSize(input: EngineInput, plan: DayPlan, kept: Set<Requirement>): Int {
        val candidates = candidates(input, emptySet(), plan, kept) ?: return 0
        val feasibleCores = candidates.cores()
            .filter { feasible(it, plan, kept, candidates.completions.from(0, it)) }
            .take(minOf(TOP_N, CORE_BEAM))
            .count()
        if (feasibleCores >= TOP_N) return TOP_N
        return assemble(input, TOP_N, emptySet(), null, CORE_BEAM, BEAM_PER_CORE, plan, kept).size
    }

    /** True when some item passes [usable] (the wash rule) and [pick]. */
    private fun anyUsable(input: EngineInput, pick: (EngineItem) -> Boolean): Boolean =
        input.candidates.any { usable(it, input) && pick(it) }

    /**
     * Steps 1–8 at fixed beam sizes (no widening): prepare the candidates, pick [coreBeam] cores,
     * extend each one separately through the optional slots keeping [beamPerCore] partials,
     * then pick the page. Every returned outfit meets every requirement in [kept] for the day
     * [plan]; [context] is stage 2's view of the day. The page is [pickShownPage]'s when
     * [shownPage], otherwise [selectDiverse]'s. Internal so tests can run the search without
     * widening.
     */
    internal fun assemble(
        input: EngineInput,
        topN: Int,
        exclude: Set<Set<Long>>,
        random: Random?,
        coreBeam: Int,
        beamPerCore: Int,
        plan: DayPlan = DayPlan.NONE,
        kept: Set<Requirement> = emptySet(),
        context: StageTwoContext = StageTwoContext.NEUTRAL,
        shownPage: Boolean = false,
    ): List<OutfitCombo> {
        if (topN == 0) return emptyList()
        val candidates = candidates(input, exclude, plan, kept) ?: return emptyList()
        val itemScores = candidates.itemScores
        val slots = candidates.slots

        // Stage 2's context applies term by term once the slots it reads are decided, so a
        // partial is not judged short of insulation still to come: the warmth fit once every
        // remaining slot that could add insulation to the partial is decided (shoes and the
        // general accessory included; a slot whose options all add 0 clo does not wait), each
        // relaxed term once its slots are. A complete outfit is scored with exactly `context`.
        fun contextFor(items: List<EngineItem>, remaining: List<Slot>): StageTwoContext = StageTwoContext(
            warmthNeedClo = if (remaining.none { it.canAddInsulationTo(items) }) context.warmthNeedClo else null,
            relaxedFootwearPreferred = context.relaxedFootwearPreferred &&
                remaining.none { it.kind == SlotKind.FOOTWEAR },
            relaxedRainPreferred = context.relaxedRainPreferred &&
                remaining.none { it.kind == SlotKind.OUTERWEAR || it.kind == SlotKind.FOOTWEAR },
        )
        val score = { items: List<EngineItem>, remaining: List<Slot> ->
            scoreCombo(
                items, itemScores,
                context = contextFor(items, remaining),
                coWear = input.coWear,
                itemNeighbors = input.itemNeighbors,
                subcategoryCoWear = input.subcategoryCoWear,
                tasteWeights = input.tasteWeights,
            )
        }
        val tieBreak = compareBy<Scored> { tieBreakKey(it.items, input) }
        fun select(candidates: List<Scored>, k: Int): List<Scored> =
            selectTopK(candidates, { it.score }, k, random, TEMPERATURE, tieBreak)

        // 4. Cores: Top × Bottom pairs, then OnePieces; shown cores rank after unshown ones.
        //    With no optional slot a core is a complete outfit, so exclusion applies here. A core
        //    that cannot meet the kept requirements whatever the slots add is dropped before the
        //    selection, so it never takes a beam place.
        val excludeCores = slots.isEmpty() && exclude.isNotEmpty()
        val cores = mutableListOf<Scored>()
        val completions = candidates.completions
        for (items in candidates.cores()) {
            if (excludeCores && items.idSet() in exclude) continue
            if (!feasible(items, plan, kept, completions.from(0, items))) continue
            cores.add(Scored(items, score(items, slots)))
        }
        if (cores.isEmpty()) return emptyList()
        val shownCores = excludedCores(exclude, input)
        val (unshownCores, seenCores) = cores.partition { it.items.idSet() !in shownCores }
        val pickedCores = select(unshownCores, coreBeam).let { picked ->
            if (picked.size >= coreBeam) picked else picked + select(seenCores, coreBeam - picked.size)
        }

        // 5–6. Extend each core on its own beam through the slots; drop partials that can no
        //      longer meet the kept requirements, and excluded keys at the last slot, before
        //      each selection.
        val complete = mutableListOf<Scored>()
        for (core in pickedCores) {
            var partials = listOf(core)
            slots.forEachIndexed { index, slot ->
                val isLast = index == slots.lastIndex
                val remaining = slots.subList(index + 1, slots.size)
                val extended = ArrayList<Scored>(partials.size * (slot.options.size + 1))
                for (partial in partials) {
                    for (option in slot.optionsFor(partial.items)) {
                        val items = if (option == null) partial.items else partial.items + option
                        if (isLast && exclude.isNotEmpty() && items.idSet() in exclude) continue
                        if (!feasible(items, plan, kept, completions.from(index + 1, items))) continue
                        extended.add(Scored(items, score(items, remaining)))
                    }
                }
                partials = select(extended, beamPerCore)
            }
            complete.addAll(partials)
        }
        if (complete.isEmpty()) return emptyList()

        // 8. Final pick: order every complete outfit, then the shown page (two-item difference)
        //    or diversity by core, + fill.
        val ordered = select(complete, complete.size).map { OutfitCombo(items = it.items, score = it.score) }
        return if (shownPage) {
            pickShownPage(ordered, topN, shownCores = shownCores)
        } else {
            selectDiverse(ordered, topN, shownCores = shownCores)
        }
    }

    /**
     * Steps 1–3 and the slots: the usable items that pass the item-level part of [kept], their
     * item scores, the candidates per role (score order, items in [exclude] after the others,
     * near-identical items dropped; both sorts are stable), and the optional slots that have
     * options. Null when no item is left.
     */
    private fun candidates(
        input: EngineInput,
        exclude: Set<Set<Long>>,
        plan: DayPlan,
        kept: Set<Requirement>,
    ): Candidates? {
        // 1. Hard filter: wash status, then the item-level part of the kept requirements
        //    (occasion on core items, no heavy items on a hot day).
        val safeItems = input.candidates.filter { usable(it, input) && allowedToday(it, plan, kept) }
        if (safeItems.isEmpty()) return null

        // 2. Score each item individually
        val itemScores: Map<Long, Double> = safeItems.associateBy(
            keySelector = { it.id },
            valueTransform = { item -> itemScore(item, input) }
        )

        // 3. Candidates per role: score order, shown items after unshown (so the dedupe keeps
        //    the unshown twin), near-identical items dropped. Both sorts are stable.
        val shownItemIds: Set<Long> = exclude.flatMapTo(mutableSetOf()) { it }
        val byRole: Map<String, List<EngineItem>> = safeItems
            .groupBy { it.outfitRole ?: "Other" }
            .mapValues { (_, items) ->
                items
                    .sortedByDescending { itemScores[it.id] ?: 1.0 }
                    .let { sorted ->
                        if (shownItemIds.isEmpty()) sorted else sorted.sortedBy { it.id in shownItemIds }
                    }
                    .deduplicateByColorAndSubcategory()
            }
        // Only slots with options take part, so the last selection (where exclusion applies)
        // is the last slot that really decides something. A scarf or hat goes in the warmth
        // accessory slot when the day needs warmth (so never twice); otherwise it is an ordinary
        // accessory.
        val accessories = byRole[ROLE_ACCESSORY].orEmpty()
        val warmthNeeded = (plan.warmthNeedClo ?: 0.0) > 0.0
        val (warmthAccessories, otherAccessories) = accessories.partition(Slots::isWarmthAccessory)
        val slots = listOf(
            Slot(SlotKind.MID_LAYER, byRole[ROLE_TOP].orEmpty().filter(Slots::isMidLayer)),
            Slot(SlotKind.OUTERWEAR, byRole[ROLE_OUTERWEAR].orEmpty()),
            Slot(SlotKind.FOOTWEAR, byRole[ROLE_FOOTWEAR].orEmpty(), noneAllowed = Requirement.FOOTWEAR !in kept),
            Slot(SlotKind.WARMTH_ACCESSORY, if (warmthNeeded) warmthAccessories else emptyList()),
            Slot(SlotKind.ACCESSORY, if (warmthNeeded) otherAccessories else accessories),
        ).filter { it.options.isNotEmpty() }
        return Candidates(itemScores, byRole, slots)
    }

    /** What [candidates] prepares for one search. */
    private class Candidates(
        val itemScores: Map<Long, Double>,
        val byRole: Map<String, List<EngineItem>>,
        val slots: List<Slot>,
    ) {
        val completions = Completions(slots)

        /** Every core, unfiltered: Top × Bottom pairs, then OnePieces. */
        fun cores(): Sequence<List<EngineItem>> = sequence {
            for (top in byRole[ROLE_TOP].orEmpty()) {
                for (bottom in byRole[ROLE_BOTTOM].orEmpty()) yield(listOf(top, bottom))
            }
            for (piece in byRole[ROLE_ONEPIECE].orEmpty()) yield(listOf(piece))
        }
    }

    /** A (partial) outfit and its un-noised outfit score. */
    private class Scored(val items: List<EngineItem>, val score: Double)

    // -------------------------------------------------------------------------
    // Requirements and slots
    // -------------------------------------------------------------------------

    /**
     * True when [items] meets every requirement in [kept] for the day [plan]. Every complete
     * outfit [assemble] returns does; internal so tests can assert it.
     */
    internal fun meetsAll(items: List<EngineItem>, plan: DayPlan, kept: Set<Requirement>): Boolean =
        feasible(items, plan, kept, NO_COMPLETION)

    /**
     * True when the (partial) outfit [items] can still be completed to meet every requirement in
     * [kept]: its items pass the item-level checks ([allowedToday]), and one of the reachable
     * [completions] of its remaining slots (see [Completions]) jointly lands its insulation in the
     * kept window (at least the need under WARMTH, at most need + [Warmth.NOT_TOO_WARM_MARGIN_CLO]
     * under NOT_TOO_WARM) and adds the rain gear and shoes it still lacks under RAIN and FOOTWEAR.
     * The check is exact, since one completion must satisfy every bound at once.
     */
    private fun feasible(
        items: List<EngineItem>,
        plan: DayPlan,
        kept: Set<Requirement>,
        completions: IntArray,
    ): Boolean {
        if (items.any { !allowedToday(it, plan, kept) }) return false
        if (kept.isEmpty()) return true
        var own = 0
        for (item in items) own = Completions.combine(own, Completions.code(item))
        val need = plan.warmthNeedClo
        val minClo = if (Requirement.WARMTH in kept && need != null) {
            Warmth.needCentiClo(need)
        } else {
            Int.MIN_VALUE
        }
        val maxClo = if (Requirement.NOT_TOO_WARM in kept && need != null) {
            Warmth.maxCentiClo(need)
        } else {
            Int.MAX_VALUE
        }
        val needsRain = Requirement.RAIN in kept && own and Completions.RAIN_BIT == 0
        val needsShoes = Requirement.FOOTWEAR in kept && own and Completions.SHOES_BIT == 0
        val ownClo = Completions.clo(own)
        return completions.any { completion ->
            (ownClo + Completions.clo(completion)) in minClo..maxClo &&
                (!needsRain || completion and Completions.RAIN_BIT != 0) &&
                (!needsShoes || completion and Completions.SHOES_BIT != 0)
        }
    }

    /**
     * The reachable completions of every suffix of [slots]: each completion is what filling the
     * slots from some index on can add — its insulation in hundredths of a clo (clo levels are
     * discrete, so this is exact), whether it adds rain gear, and whether it adds shoes — packed
     * into an Int ([code]). Each slot contributes "none" (when allowed) or one of its options.
     * The mid-layer slot comes in two variants, since it is offered only over a base top.
     */
    private class Completions(private val slots: List<Slot>) {
        private val withMidLayer = suffixes(includeMidLayer = true)
        private val withoutMidLayer = suffixes(includeMidLayer = false)

        /**
         * The completions of the slots from [from] on, for the (partial) outfit [items]. Independent
         * of the mid-layer slot's position: once [from] is past it, both variants are equal.
         */
        fun from(from: Int, items: List<EngineItem>): IntArray =
            if (slots.any { it.kind == SlotKind.MID_LAYER && !it.availableTo(items) }) {
                withoutMidLayer[from]
            } else {
                withMidLayer[from]
            }

        private fun suffixes(includeMidLayer: Boolean): List<IntArray> {
            val result = arrayOfNulls<IntArray>(slots.size + 1)
            result[slots.size] = NO_COMPLETION
            for (i in slots.indices.reversed()) {
                val slot = slots[i]
                val contributions = HashSet<Int>()
                if (slot.noneAllowed || (slot.kind == SlotKind.MID_LAYER && !includeMidLayer)) contributions += 0
                if (slot.kind != SlotKind.MID_LAYER || includeMidLayer) slot.options.mapTo(contributions, ::code)
                val reachable = HashSet<Int>()
                for (rest in result[i + 1]!!) for (c in contributions) reachable += combine(rest, c)
                result[i] = reachable.toIntArray()
            }
            return result.map { it!! }
        }

        companion object {
            const val SHOES_BIT = 1
            const val RAIN_BIT = 2

            fun code(item: EngineItem): Int =
                (Warmth.centiClo(item.warmthLevel) shl 2) or
                    (if (item.isRainGear()) RAIN_BIT else 0) or
                    (if (item.outfitRole == ROLE_FOOTWEAR) SHOES_BIT else 0)

            fun combine(a: Int, b: Int): Int = ((clo(a) + clo(b)) shl 2) or ((a or b) and 3)

            fun clo(code: Int): Int = code shr 2
        }
    }

    /**
     * The item-level part of the kept requirements: under OCCASION a core item (Top, Bottom,
     * OnePiece, and so the mid-layer) must be tagged for the day's occasion or have no occasion
     * tags; under NOT_TOO_WARM no HEAVY item on a day whose high is at least
     * [Warmth.HEAVY_EXCLUDED_FROM_C]. Whatever is kept, no open footwear when the low is below
     * [Warmth.OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C] (spec resolution 12).
     */
    private fun allowedToday(item: EngineItem, plan: DayPlan, kept: Set<Requirement>): Boolean {
        if (isOpenOnColdDay(item, plan)) return false
        if (Requirement.OCCASION in kept && item.outfitRole in CORE_ROLES) {
            val occasion = plan.occasion
            if (occasion != null && item.occasionIds.isNotEmpty() && occasion.id !in item.occasionIds) return false
        }
        if (Requirement.NOT_TOO_WARM in kept && item.warmthLevel == WarmthLevel.HEAVY) {
            val highC = plan.highC
            if (highC != null && highC >= Warmth.HEAVY_EXCLUDED_FROM_C) return false
        }
        return true
    }

    /** Open footwear on a day whose low is below [Warmth.OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C]. */
    /**
     * Whether [item] is the kind of item that meets [requirement], for blaming a relaxed requirement
     * on the wash ([EngineResult.washWouldKeep]): rain gear for RAIN, closed-enough shoes for FOOTWEAR,
     * an insulating item for WARMTH, a core item tagged for the occasion (or untagged) for OCCASION.
     * NOT_TOO_WARM is never blamed on the wash.
     */
    private fun meetsInTheWash(item: EngineItem, requirement: Requirement, plan: DayPlan): Boolean =
        when (requirement) {
            Requirement.RAIN -> item.isRainGear()
            Requirement.FOOTWEAR -> item.outfitRole == ROLE_FOOTWEAR && !isOpenOnColdDay(item, plan)
            Requirement.WARMTH -> item.warmthLevel != WarmthLevel.NONE
            Requirement.OCCASION -> item.outfitRole in CORE_ROLES &&
                (item.occasionIds.isEmpty() || plan.occasion?.id in item.occasionIds)
            Requirement.NOT_TOO_WARM -> false
        }

    private fun isOpenOnColdDay(item: EngineItem, plan: DayPlan): Boolean {
        val lowC = plan.lowC ?: return false
        return lowC < Warmth.OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C && Slots.isOpenFootwear(item)
    }

    private enum class SlotKind { MID_LAYER, OUTERWEAR, FOOTWEAR, WARMTH_ACCESSORY, ACCESSORY }

    /**
     * One optional slot and its candidates. A partial takes "none" (unless [noneAllowed] is false)
     * or one candidate; the mid-layer is offered only over a base top, never as the core top.
     */
    private class Slot(val kind: SlotKind, val options: List<EngineItem>, val noneAllowed: Boolean = true) {
        /** True when some option of this slot is open to [items] and adds insulation. */
        fun canAddInsulationTo(items: List<EngineItem>): Boolean =
            availableTo(items) && options.any { Warmth.centiClo(it.warmthLevel) > 0 }

        fun availableTo(items: List<EngineItem>): Boolean =
            kind != SlotKind.MID_LAYER || items.any(Slots::isBaseTop)

        fun optionsFor(items: List<EngineItem>): List<EngineItem?> {
            val none: List<EngineItem?> = if (noneAllowed) listOf(null) else emptyList()
            if (!availableTo(items)) return none
            if (kind != SlotKind.MID_LAYER) return none + options
            val coreTop = items.first { it.outfitRole == ROLE_TOP }
            return none + options.filter { it.id != coreTop.id }
        }
    }

    private fun List<EngineItem>.idSet(): Set<Long> = mapTo(HashSet(size)) { it.id }

    /** The cores of the excluded combos, resolving each key's item IDs to their input roles. */
    private fun excludedCores(exclude: Set<Set<Long>>, input: EngineInput): Set<Set<Long>> {
        if (exclude.isEmpty()) return emptySet()
        val itemById: Map<Long, EngineItem> = input.candidates.associateBy { it.id }
        return exclude
            .map { key -> baseCoreIds(key.mapNotNull { itemById[it] }.filter { it.outfitRole in CORE_ROLES }) }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    // -------------------------------------------------------------------------
    // Diversity selection
    // -------------------------------------------------------------------------

    /**
     * Greedily takes combos from [sorted] whose core ([core]: Top(s) + Bottom IDs, or the OnePiece ID)
     * has not been picked yet and is not in [shownCores] (cores of combos already shown this
     * session), up to [topN]. If that yields fewer than [topN], the remaining slots are filled
     * from the skipped combos in their sorted order, so no valid outfit is dropped just for
     * sharing a core.
     */
    private fun selectDiverse(
        sorted: List<OutfitCombo>,
        topN: Int,
        shownCores: Set<Set<Long>> = emptySet(),
    ): List<OutfitCombo> {
        val picked = mutableListOf<OutfitCombo>()
        val skipped = mutableListOf<OutfitCombo>()
        val seenCores = shownCores.toMutableSet()
        for (combo in sorted) {
            if (picked.size == topN) break
            if (seenCores.add(combo.core())) picked.add(combo) else skipped.add(combo)
        }
        if (picked.size < topN) {
            picked.addAll(skipped.take(topN - picked.size))
        }
        return picked
    }


    // -------------------------------------------------------------------------
    // Step 1 — Hard filter
    // -------------------------------------------------------------------------

    /**
     * An item is usable when it is clean, or the wash is included. The occasion is a requirement
     * ([Requirement.OCCASION]), applied in [assemble] only while it is kept.
     */
    private fun usable(item: EngineItem, input: EngineInput): Boolean =
        item.isClean || input.includeWash

    // -------------------------------------------------------------------------
    // Step 2 — Per-item suitability scoring
    // -------------------------------------------------------------------------

    /**
     * Per-item score: the wear-recency multiplier times the season preference. Internal so the
     * ViewModel's AI hint scores use exactly the engine's logic.
     */
    internal fun itemScore(item: EngineItem, input: EngineInput): Double =
        recencyMultiplier(item, input) * seasonPreference(item, input)

    /**
     * × [OUT_OF_SEASON_ITEM] when [EngineInput.calendarSeason] is known and the item is tagged
     * only for other seasons (neither today's season nor "All Season"). Untagged items are neutral.
     */
    private fun seasonPreference(item: EngineItem, input: EngineInput): Double {
        val season = input.calendarSeason ?: return 1.0
        if (item.seasonNames.isEmpty()) return 1.0
        return if (season in item.seasonNames || ALL_SEASON in item.seasonNames) 1.0 else OUT_OF_SEASON_ITEM
    }

    /**
     * Wear-recency multiplier: × [MULTIPLIER_WORN_RECENTLY] when worn ≤ [RECENT_WEAR_DAYS]
     * days before [EngineInput.today], × [BONUS_NOT_WORN_LATELY] when ≥ [STALE_WEAR_DAYS]
     * days before. Neutral (1.0) when `today` is null, the item was never worn, the date is
     * unparseable (only the first 10 chars, `YYYY-MM-DD`, are read) or lies in the future.
     */
    private fun recencyMultiplier(item: EngineItem, input: EngineInput): Double {
        val today = input.today ?: return 1.0
        val raw = input.lastWornDates[item.id]?.lastWornDate ?: return 1.0
        val lastWorn = runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() ?: return 1.0
        val days = lastWorn.daysUntil(today)
        return when {
            days < 0 -> 1.0 // future date → neutral
            days <= RECENT_WEAR_DAYS -> MULTIPLIER_WORN_RECENTLY
            days >= STALE_WEAR_DAYS -> BONUS_NOT_WORN_LATELY
            else -> 1.0
        }
    }

    // -------------------------------------------------------------------------
    // Step 3 — Color deduplication per role
    // -------------------------------------------------------------------------

    /**
     * Within a list of candidates for the same role slot, remove items that share
     * the same [colorDedupKey] (colour names + subcategoryId + warmth + rain-readiness). Keeps the first occurrence
     * (highest-ranked after sorting by score).
     *
     * Colour names, not families: harmony reads each item's colour, so Navy and Royal Blue
     * (both Cool) or a Black and a White tee (both Neutral) must stay distinct. An item with
     * neither hexes nor families has a unique key (its own ID), so it is never deduplicated.
     */
    private fun List<EngineItem>.deduplicateByColorAndSubcategory(): List<EngineItem> {
        val seen = mutableSetOf<String>()
        return filter { item -> seen.add(item.colorDedupKey()) }
    }

    // -------------------------------------------------------------------------
    // Step 7 — Outfit-level score
    // -------------------------------------------------------------------------

    /**
     * `meanItem × [W·H + (1 − W)·R] × warmthFit × relaxedTerms × dirtyTerm`, over all item pairs of the combo:
     * `R` = color harmony × pattern mixing × the geometric mean of [PairScorer.formalityTerm],
     * `H` = the geometric mean of the pairs' history lifts, `W` = the mean of their weights.
     *
     * When [tasteWeights] is not [com.closet.features.recommendations.engine.learning.TasteWeights.DEFAULT],
     * scales the baseline default score by the personalized log-linear conditional logit deviation
     * $\exp((\beta - \beta_0)^\top x)$ over the 10 features extracted by
     * [com.closet.features.recommendations.engine.learning.OutfitFeatureExtractor].
     */
    internal fun scoreCombo(
        items: List<EngineItem>,
        itemScores: Map<Long, Double>,
        context: StageTwoContext,
        coWear: CoWearStats,
        itemNeighbors: Map<Long, List<ItemNeighbor>> = emptyMap(),
        subcategoryCoWear: CoWearStats = CoWearStats.EMPTY,
        tasteWeights: com.closet.features.recommendations.engine.learning.TasteWeights =
            com.closet.features.recommendations.engine.learning.TasteWeights.DEFAULT,
    ): Double {
        // Mean of individual item scores
        val meanScore = items.map { itemScores[it.id] ?: 1.0 }.average()

        // Taste: the rules R (color harmony × pattern mixing × formality), blended with the
        // co-wear habit H by its weight W. With no history W = 0 and this is exactly R, applied
        // term by term as before pair scoring existed (cold-start parity).
        var multiplier = 1.0
        var habitWeightSum = 0.0
        var logLiftSum = 0.0
        var formalityProduct = 1.0
        var pairCount = 0
        for (i in items.indices) {
            for (j in i + 1 until items.size) {
                val history = PairScorer.history(
                    items[i],
                    items[j],
                    coWear,
                    itemNeighbors,
                    subcategoryCoWear
                )
                habitWeightSum += history.weight
                logLiftSum += ln(history.lift)
                formalityProduct *= PairScorer.formalityTerm(items[i], items[j])
                pairCount++
            }
        }
        val colorHarmony = colorHarmonyMultiplier(items)
        val patternMixing = patternMixingMultiplier(items)
        val formality = if (pairCount == 0) 1.0 else formalityProduct.pow(1.0 / pairCount)
        val habitWeight = if (pairCount == 0) 0.0 else habitWeightSum / pairCount
        if (habitWeight == 0.0) {
            multiplier *= colorHarmony
            multiplier *= patternMixing
            multiplier *= formality
        } else {
            val rules = colorHarmony * patternMixing * formality
            val habit = exp(logLiftSum / pairCount)
            multiplier *= habitWeight * habit + (1.0 - habitWeight) * rules
        }

        // Mild preferences, outside the blend.
        multiplier *= warmthFit(items, context.warmthNeedClo)
        multiplier *= relaxedTerms(items, context)
        multiplier *= dirtyTerm(items)

        val defaultScore = meanScore * multiplier
        if (tasteWeights.isDefault) return defaultScore

        val features = com.closet.features.recommendations.engine.learning.OutfitFeatureExtractor.extract(
            items = items,
            itemScores = itemScores,
            context = context,
            coWear = coWear,
            itemNeighbors = itemNeighbors,
            subcategoryCoWear = subcategoryCoWear,
        )
        return defaultScore * exp(tasteWeights.deltaDot(features))
    }

    /** × [DIRTY_OUTFIT] when any item is not clean. */
    private fun dirtyTerm(items: List<EngineItem>): Double =
        if (items.any { !it.isClean }) DIRTY_OUTFIT else 1.0

    // -------------------------------------------------------------------------
    // Color harmony scoring
    // -------------------------------------------------------------------------

    /**
     * The outfit's color harmony multiplier, [ColorHarmony.factors]' combined value (color v2,
     * #81): over every pair of items with a harmony color (their largest-share tag that neither
     * wears as neutral nor has chroma below [ColorHarmony.C_FLOOR]), the share-weighted geometric
     * mean of each pair's term, so the effect does not compound with outfit size.
     *
     * A pair's term is its hue band on the painter's wheel ([ColorHarmony.hueMultiplier]:
     * analogous ≤ 60° or complementary ≥ 150° × 1.05, else 1.0); a same-family pair takes
     * `max(familyRule, hueTerm)` ([ColorHarmony.familyRule]) so same-family cohesion keeps its
     * +0.10. Items with no harmony color (all neutral, untagged or unparseable) sit out.
     */
    private fun colorHarmonyMultiplier(items: List<EngineItem>): Double =
        if (colorHarmonyEnabled) ColorHarmony.factors(items).combined else 1.0

    // -------------------------------------------------------------------------
    // Pattern mixing scoring
    // -------------------------------------------------------------------------

    private fun patternMixingMultiplier(items: List<EngineItem>): Double {
        val patternedCount = items.count { !it.isPatternSolid }
        return when {
            patternedCount == 0 -> 1.0
            patternedCount == 1 -> 1.0 + BONUS_ONE_PATTERNED   // +0.10
            else -> MULTIPLIER_MULTI_PATTERNED                  // × 0.75
        }
    }

    // -------------------------------------------------------------------------
    // Tie-breaking
    // -------------------------------------------------------------------------

    /**
     * Returns a tie-break key for a (partial) outfit used for ascending sort (smallest key wins).
     *
     * Rule: among tied combos, the one whose *most-recently-worn item* is the oldest
     * (i.e. least recently worn overall) wins — favouring combos that haven't been
     * worn in a while.
     *
     * It orders strict (no-[Random]) selections. Exact score ties are common (at cold start
     * most outfits score the same); in a seeded Gumbel-top-k selection their draws break such
     * ties uniformly at random instead, and the recency multiplier covers wear history there.
     *
     * Implementation:
     * 1. Map each item to its last-worn date string, or [NEVER_WORN_SENTINEL] ("") if
     *    the item has never been logged.
     * 2. Take the maximum date string across the combo's items — this represents the
     *    combo's most-recently-worn item. YYYY-MM-DD lexicographic order equals
     *    chronological order, so `maxOrNull()` is correct.
     * 3. The combo with the *smallest* max date (i.e. the most-recently-worn item is
     *    furthest in the past) wins the tie.
     *
     * NEVER_WORN_SENTINEL semantics: "" < any YYYY-MM-DD string, so a combo that
     * contains at least one never-worn item will have a max of "" only when *all*
     * items are never-worn. Mixed combos (some worn, some not) correctly rank by the
     * worn item's date.
     */
    private fun tieBreakKey(items: List<EngineItem>, input: EngineInput): String {
        val dates = items.map { item ->
            input.lastWornDates[item.id]?.lastWornDate ?: NEVER_WORN_SENTINEL
        }
        return dates.maxOrNull() ?: NEVER_WORN_SENTINEL
    }
}

/**
 * The combo's core: its Top + Bottom IDs, or its OnePiece ID. A mid-layer over a base top is not
 * part of it (a sweater worn as the only top is). Two combos with the same core differ only in
 * mid-layer, outerwear, footwear or accessories.
 */
internal fun OutfitCombo.core(): Set<Long> =
    baseCoreIds(items.filter { it.outfitRole in OutfitRecommendationEngine.CORE_ROLES })

/** The IDs of [coreItems] (core-role items), leaving out a mid-layer when they also hold a base top. */
internal fun baseCoreIds(coreItems: List<EngineItem>): Set<Long> {
    val hasBaseTop = coreItems.any(Slots::isBaseTop)
    return coreItems.filterNot { hasBaseTop && Slots.isMidLayer(it) }.mapTo(HashSet()) { it.id }
}

/**
 * True when this combo and [other] are different outfits: one of them has at least two items the
 * other lacks (`max(|A - B|, |B - A|) >= 2` over the item-ID sets). A one-item swap is not.
 */
internal fun OutfitCombo.differsFrom(other: OutfitCombo): Boolean {
    val mine = key()
    val theirs = other.key()
    return maxOf(mine.count { it !in theirs }, theirs.count { it !in mine }) >= 2
}

/**
 * What stage 2 needs to know about the day beyond the items.
 *
 * @property warmthNeedClo            The day's insulation need (clo), or null for no warmth term.
 * @property relaxedFootwearPreferred FOOTWEAR is active but relaxed, and some usable footwear exists.
 * @property relaxedRainPreferred     RAIN is active but relaxed, and some usable rain gear exists.
 */
internal data class StageTwoContext(
    val warmthNeedClo: Double?,
    val relaxedFootwearPreferred: Boolean,
    val relaxedRainPreferred: Boolean,
) {
    companion object {
        val NEUTRAL = StageTwoContext(null, false, false)
    }
}

/**
 * The warmth fit: `exp(-SHORTFALL_PER_CLO * max(0, need - clo) - OVERSHOOT_PER_CLO * max(0, clo - need))`,
 * with `clo` the outfit's [Warmth.outfitClo], so a shortfall costs ten times what the same
 * overshoot does. 1.0 when [needClo] is null (no temperature known).
 */
internal fun warmthFit(items: List<EngineItem>, needClo: Double?): Double {
    if (needClo == null) return 1.0
    val clo = Warmth.outfitClo(items)
    return exp(
        -OutfitRecommendationEngine.SHORTFALL_PER_CLO * maxOf(0.0, needClo - clo) -
            OutfitRecommendationEngine.OVERSHOOT_PER_CLO * maxOf(0.0, clo - needClo),
    )
}

/**
 * The relaxed terms: × [OutfitRecommendationEngine.RELAXED_PREFERENCE] when
 * [StageTwoContext.relaxedFootwearPreferred] and the outfit has no footwear, and again when
 * [StageTwoContext.relaxedRainPreferred] and it has no rain-ready outerwear or footwear. 1.0 on a
 * strict rung, where both flags are false.
 */
internal fun relaxedTerms(items: List<EngineItem>, context: StageTwoContext): Double {
    var multiplier = 1.0
    if (context.relaxedFootwearPreferred &&
        items.none { it.outfitRole == OutfitRecommendationEngine.ROLE_FOOTWEAR }
    ) {
        multiplier *= OutfitRecommendationEngine.RELAXED_PREFERENCE
    }
    if (context.relaxedRainPreferred && items.none { it.isRainGear() }) {
        multiplier *= OutfitRecommendationEngine.RELAXED_PREFERENCE
    }
    return multiplier
}

private fun EngineItem.isRainGear(): Boolean =
    rainReady &&
        (outfitRole == OutfitRecommendationEngine.ROLE_OUTERWEAR || outfitRole == OutfitRecommendationEngine.ROLE_FOOTWEAR)
