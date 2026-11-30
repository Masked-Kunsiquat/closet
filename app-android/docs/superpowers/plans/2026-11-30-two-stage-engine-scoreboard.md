# Two-stage engine scoreboard: before and after (#147)

Before: the baseline recorded on the pre-PR engine (b4826d13). After: engine commit b7005a3b (the two-stage engine plus the base-core ruling: a mid-layer over a base top is not part of an outfit's core for diversity and exclusion).
Rates are fails/applicable (shown suggestions, up to 3 per evaluation day; THREE_DIFFER per day).
Lower is better except hit@10.

## Gate

WARM_ENOUGH, RAIN_READY and THREE_DIFFER each improve for 5 of 5 personas (required: 4 of 5). Passed.

## hit@10 and no-result days

| Persona | hit@10 before | hit@10 after | no-result before | no-result after |
|---|---|---|---|---|
| office-commuter-menswear | 49/68 | 47/68 | 0 | 0 |
| office-commuter-womenswear | 58/71 | 42/71 | 0 | 0 |
| creature-of-habit-menswear | 56/64 | 59/64 | 3 | 0 |
| mix-and-matcher-womenswear | 49/73 | 44/73 | 0 | 0 |
| active-student | 51/69 | 53/69 | 4 | 0 |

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
| WARM_ENOUGH | 86/168 -> 67/168 | 70/174 -> 60/174 | 80/183 -> 30/192 | 48/219 -> 10/219 | 86/129 -> 33/141 |
| NOT_TOO_WARM | 0/72 -> 0/72 | 0/72 -> 0/72 | 5/18 -> 1/21 | 0/156 -> 0/156 | 0/0 -> 0/0 |
| RAIN_READY | 29/36 -> 17/36 | 16/33 -> 0/33 | 36/78 -> 22/78 | 1/3 -> 0/3 | 35/75 -> 7/81 |
| FORMALITY | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 7/192 | 0/219 -> 1/219 | 0/192 -> 0/207 |
| CLEAN | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 0/192 | 0/219 -> 0/219 | 0/192 -> 0/207 |
| NO_DOUBLED_SLOTS | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 0/192 | 0/219 -> 0/219 | 0/192 -> 0/207 |
| THREE_DIFFER | 36/68 -> 1/68 | 25/71 -> 7/71 | 39/61 -> 4/64 | 45/73 -> 0/73 | 41/65 -> 9/69 |
| NOT_ON_REPEAT | 0/132 -> 0/132 | 0/152 -> 0/153 | 0/123 -> 0/126 | 0/159 -> 0/159 | 0/119 -> 0/132 |

## Regressions for the owner to accept

- hit@10 fell for office-commuter-menswear (49 to 47 of 68) and office-commuter-womenswear (58 to 42 of 71) and mix-and-matcher-womenswear (49 to 44 of 73); active-student (51 to 53 of 69) and creature-of-habit (56 to 59 of 64) rose.
  - Measurement mechanism: the scoreboard's hit rule (`Scoreboard.kt`, the hit@10 check) treats every Tops item in a suggestion as core, so a mid-layered suggestion (shirt + cardigan + trousers) is a miss against an unlayered worn outfit (shirt + trousers). The engine now offers mid-layers, which the pre-PR engine did not. Creature-of-habit, who often layers (25/64 layered-core days), rose.
  - The base-core change (a mid-layer over a base top no longer makes a separate core for diversity and exclusion) moved hit@10 by: office-commuter-menswear 47 to 47, office-commuter-womenswear 44 to 42, creature-of-habit 59 to 59, mix-and-matcher-womenswear 42 to 44, active-student 50 to 53. Net +1 hit over the five personas; womenswear commuter went down by 2 and I cannot attribute that.
  - The remaining drop is, as far as I can tell, the measurement of mid-layer suggestions plus the hard requirements pruning outfits the persona used to be matched by. I did not trace individual days, so the split between the two is not measured. Follow-up: decide the scoreboard's hit rule for mid-layers (for example, ignore a mid-layer when a base top is present).
- FORMALITY rose for creature-of-habit-menswear (0/183 to 7/192) and mix-and-matcher-womenswear (0/219 to 1/219).
  - Footwear is no longer occasion-filtered (spec resolution 3), so a Casual-only shoe (for example creature-of-habit's white trainers, formality 1) can go with a Work shirt or trousers (formality 4). Formality coherence is only a stage-2 multiplier (x0.85 per pair with an occasion-level gap of 2 or more, `PairScorer.formalityTerm`), diluted by the geometric mean over pairs, and occasion-derived levels can miss a gap entirely (heels tagged Date Night and Work come out at 3.5 against a Casual tee at 2).
  - Owner option: make footwear's occasion fit a stage-2 preference, or a relaxable part of the requirements, in a follow-up.
