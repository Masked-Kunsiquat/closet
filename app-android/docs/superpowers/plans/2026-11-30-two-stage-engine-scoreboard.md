# Two-stage engine scoreboard: before and after (#147)

Before: the baseline recorded on the pre-PR engine (b4826d13). After: engine commit dfda3816. That is the two-stage engine plus the base-core ruling (a mid-layer over a base top is not part of an outfit's core for diversity and exclusion) and the owner's calibration decisions below (including resolution 12, no open shoes on a cold day), measured with the scoreboard's updated hit rule. The later hat fix (60a727ef: a scarf or hat is an ordinary accessory when the day needs no warmth) left every number unchanged. The CodeRabbit fixes (fa3398e2: one centi-clo rounding for the planner and assembly, an owned warmth bound built by assembly's core and slot rules, a warmth fit that waits for shoes and accessories that add insulation, and duplicate removal that keeps items of different warmth or rain-readiness apart) also left every number unchanged.

The before hit@10 count was recorded under the old hit rule, and is unaffected by the hit-rule change (resolution 11): the pre-PR engine's suggested core was always exactly one Top + one Bottom, or one OnePiece (it had no mid-layer slot), so stripping a mid-layer over another top changes nothing for it, and the comparison is same-definition.
Rates are fails/applicable (shown suggestions, up to 3 per evaluation day; THREE_DIFFER per day).
Lower is better except hit@10.

## Gate

WARM_ENOUGH, RAIN_READY and THREE_DIFFER each improve for 5 of 5 personas (required: 4 of 5). Passed.

## hit@10 and no-result days

| Persona | hit@10 before | hit@10 after | no-result before | no-result after |
|---|---|---|---|---|
| office-commuter-menswear | 49/68 | 49/68 | 0 | 0 |
| office-commuter-womenswear | 58/71 | 51/71 | 0 | 0 |
| creature-of-habit-menswear | 56/64 | 59/64 | 3 | 0 |
| mix-and-matcher-womenswear | 49/73 | 44/73 | 0 | 0 |
| active-student | 51/69 | 51/69 | 4 | 0 |

## Layered-core and unreachable-core days (both unchanged)

| Persona | layered-core | unreachable-core |
|---|---|---|
| office-commuter-menswear | 18/68 | 0/68 |
| office-commuter-womenswear | 17/71 | 0/71 |
| creature-of-habit-menswear | 25/64 | 0/64 |
| mix-and-matcher-womenswear | 2/73 | 0/73 |
| active-student | 13/69 | 7/69 |

## Check fail rates (before -> after)

| Check | office-commuter-menswear | office-commuter-womenswear | creature-of-habit-menswear | mix-and-matcher-womenswear | active-student |
|---|---|---|---|---|---|
| COMPLETE | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 0/192 | 3/219 -> 0/219 | 2/192 -> 0/207 |
| WARM_ENOUGH | 86/168 -> 66/168 | 70/174 -> 54/174 | 80/183 -> 30/192 | 48/219 -> 8/219 | 86/129 -> 33/141 |
| NOT_TOO_WARM | 0/72 -> 0/72 | 0/72 -> 0/72 | 5/18 -> 1/21 | 0/156 -> 0/156 | 0/0 -> 0/0 |
| RAIN_READY | 29/36 -> 16/36 | 16/33 -> 0/33 | 36/78 -> 22/78 | 1/3 -> 0/3 | 35/75 -> 7/81 |
| FORMALITY | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 7/192 | 0/219 -> 1/219 | 0/192 -> 0/207 |
| CLEAN | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 0/192 | 0/219 -> 0/219 | 0/192 -> 0/207 |
| NO_DOUBLED_SLOTS | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 0/192 | 0/219 -> 0/219 | 0/192 -> 0/207 |
| THREE_DIFFER | 36/68 -> 0/68 | 25/71 -> 8/71 | 39/61 -> 5/64 | 45/73 -> 0/73 | 41/65 -> 7/69 |
| NOT_ON_REPEAT | 0/132 -> 0/132 | 0/152 -> 0/153 | 0/123 -> 0/126 | 0/159 -> 0/159 | 0/119 -> 0/132 |

## Owner calibration decisions

These were applied after the first measurement of the two-stage engine (the baseline recorded on b7005a3b: hit@10 47 / 42 / 59 / 44 / 53, in table order). I measured them one at a time, in the order C, then A, then B.

- **C. The hit rule ignores a mid-layer over a base top** (spec resolution 11; the scoreboard's own Sweater/Cardigan/Hoodie/Sweatshirt list). hit@10 went to 50 / 47 / 59 / 44 / 53 (+8 over the five personas). No check rate changed, as expected for a change to the measurement only.
- **A. A warm afternoon softens warmth** (resolution 9; WARMTH is a requirement only when the high is below 24 °C). hit@10 went to 49 / 47 / 59 / 43 / 53 (-2). THREE_DIFFER moved for menswear (1 to 0/68), womenswear (7 to 8/71) and creature-of-habit (4 to 5/64). WARM_ENOUGH, RAIN_READY and the other checks were unchanged.
- **B. Trench coats are rain-ready by default** (resolution 10; a new seeded Outerwear subcategory, Trench Coat). Only the womenswear commuter owns one: hit@10 went from 47 to 49/71 and WARM_ENOUGH from 60 to 57/174. RAIN_READY was already 0/33.
- **D. No open shoes on a cold day** (resolution 12; Sandals and Slippers are never usable when the day's low is below 10 °C, on every rung of the relaxation ladder). Measured on top of A to C. hit@10 went from 49 / 49 / 59 / 43 / 53 to 49 / 51 / 59 / 44 / 51 (net +1 over the five personas): womenswear commuter +2, mix-and-matcher +1, active-student -2 (cold days where the persona wore open shoes). WARM_ENOUGH went 67 to 66/168 (menswear), 57 to 54/174 (womenswear commuter) and 10 to 8/219 (mix-and-matcher), and RAIN_READY 17 to 16/36 (menswear); THREE_DIFFER 9 to 7/69 for active-student. No check rate rose.

## Regressions for the owner to accept

- hit@10 fell for office-commuter-womenswear (58 to 51 of 71) and mix-and-matcher-womenswear (49 to 44 of 73). office-commuter-menswear is unchanged (49), creature-of-habit rose (56 to 59) and active-student is unchanged (51). The total is 263 before and 254 after.
  - The scoreboard used to count a mid-layered suggestion (shirt + cardigan + trousers) as a miss against an unlayered worn outfit. The hit rule now ignores that mid-layer (C above), which recovered 8 hits.
  - The base-core change (a mid-layer over a base top no longer makes a separate core for diversity and exclusion) moved hit@10 by: office-commuter-menswear 47 to 47, office-commuter-womenswear 44 to 42, creature-of-habit 59 to 59, mix-and-matcher-womenswear 42 to 44, active-student 50 to 53. That is a net +3 hits over the five personas. The womenswear commuter went down by 2, which I cannot attribute.
  - The womenswear commuter's misses were traced day by day at the then-HEAD ef494f92 (29 misses of 71):
    - 5 were measurement: a mid-layer over a base top, since fixed by the hit rule (C above).
    - 5 were pruned by a hard requirement: 4 by NOT_TOO_WARM (a wool tunic sweater derives WARM, 0.75 clo) and 1 by OCCASION.
    - 16 were feasible but ranked 11th to 20th. 13 of them because her worn outfit fails the kept requirements: the low-based WARMTH forcing a layer on days with highs of 25 to 30 °C (since softened by resolution 9, A above), the cotton trench not being rain-ready (since resolution 10, B above), and outer layers over the warmth window.
    - 3 were other: a dress absent even with nothing kept, likely the pre-existing near-duplicate removal (one item per colour and subcategory within a role). Not confirmed.
  - mix-and-matcher-womenswear's drop (49 to 44 of 73) is not traced.
- THREE_DIFFER rose by one day for office-commuter-womenswear (7 to 8 of 71) and creature-of-habit (4 to 5 of 64) under A. Both are still far below before (25 and 39).
- FORMALITY rose for creature-of-habit-menswear (0/183 to 7/192) and mix-and-matcher-womenswear (0/219 to 1/219).
  - Footwear is no longer occasion-filtered (spec resolution 3), so a Casual-only shoe (for example creature-of-habit's white trainers, formality 1) can go with a Work shirt or trousers (formality 4).
  - Formality coherence is only a stage-2 multiplier (x0.85 per pair with an occasion-level gap of 2 or more, `PairScorer.formalityTerm`), and the geometric mean over pairs dilutes it. Occasion-derived levels can also miss a gap entirely: heels tagged Date Night and Work come out at 3.5, against a Casual tee at 2.
  - Follow-up: a separate issue will make footwear's occasion fit a ranking preference.
