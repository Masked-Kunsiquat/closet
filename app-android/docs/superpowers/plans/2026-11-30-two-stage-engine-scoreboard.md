# Two-stage engine scoreboard: before and after (#147)

Before: the baseline recorded on the pre-PR engine (b4826d13). After: engine commit fd1f23b6.
Rates are fails/applicable (shown suggestions, up to 3 per evaluation day; THREE_DIFFER per day).
Lower is better except hit@10.

## Gate

WARM_ENOUGH, RAIN_READY and THREE_DIFFER each improve for 5 of 5 personas (required: 4 of 5). Passed.

## hit@10 and no-result days

| Persona | hit@10 before | hit@10 after | no-result before | no-result after |
|---|---|---|---|---|
| office-commuter-menswear | 49/68 | 47/68 | 0 | 0 |
| office-commuter-womenswear | 58/71 | 44/71 | 0 | 0 |
| creature-of-habit-menswear | 56/64 | 59/64 | 3 | 0 |
| mix-and-matcher-womenswear | 49/73 | 42/73 | 0 | 0 |
| active-student | 51/69 | 50/69 | 4 | 0 |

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
| RAIN_READY | 29/36 -> 17/36 | 16/33 -> 0/33 | 36/78 -> 21/78 | 1/3 -> 0/3 | 35/75 -> 7/81 |
| FORMALITY | 0/204 -> 0/204 | 0/212 -> 0/213 | 0/183 -> 7/192 | 0/219 -> 1/219 | 0/192 -> 0/207 |
| CLEAN | 0 -> 0 | 0 -> 0 | 0 -> 0 | 0 -> 0 | 0 -> 0 |
| NO_DOUBLED_SLOTS | 0 -> 0 | 0 -> 0 | 0 -> 0 | 0 -> 0 | 0 -> 0 |
| THREE_DIFFER | 36/68 -> 1/68 | 25/71 -> 7/71 | 39/61 -> 4/64 | 45/73 -> 0/73 | 41/65 -> 9/69 |
| NOT_ON_REPEAT | 0/132 -> 0/132 | 0/152 -> 0/153 | 0/123 -> 0/126 | 0/159 -> 0/159 | 0/119 -> 0/132 |

## Regressions for the owner to accept

- hit@10 fell for office-commuter-menswear (49 to 47 of 68), office-commuter-womenswear (58 to 44 of 71), mix-and-matcher-womenswear (49 to 42 of 73) and active-student (51 to 50 of 69). The engine now enforces warmth, rain and not-too-warm as hard requirements and ranks with mild preferences, so the outfit the persona wore is less often in the top 10. The largest drop is office-commuter-womenswear.
- FORMALITY rose for creature-of-habit-menswear (0/183 to 7/192) and mix-and-matcher-womenswear (0/219 to 1/219): the warmth and difference rules can surface a slightly off-formality outfit when the page is relaxed.
