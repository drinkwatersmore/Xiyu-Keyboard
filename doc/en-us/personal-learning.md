# Personal learning

How Mixed mode learns from what the person chooses, and how that moves candidates. The files are
described in [settings-format.md](settings-format.md#learned-readings-file), the command that hands
the uses to the engine in [engine-contract.md](engine-contract.md).

The app decides where learning is allowed, counts and stores; the engine ranks. The code is
`ime/MixedLearning.kt`, `ime/Corrections.kt`, `ime/Predictions.kt` and `core/mixed/personal.h`.

## What one choice counts

The uses added to a reading depend on how it was chosen (`Choice`):

| How | Uses |
|---|---|
| The first candidate taken with space, Enter or punctuation | 0.3 · max(1 − P, 0.1), P being the likelihood the list gave it |
| First candidate tapped | 0.6 |
| Second | 1.0 |
| Third to fifth | 1.3 |
| Further | 1.6 |
| Chosen piece by piece | 1.8 |
| Chosen after deleting another reading of the same letters | 2.0 |

The surer the list already was, the less agreeing with it teaches, so a first place does not
strengthen itself. The kana of the letters and the letters as typed are learned like candidates;
the letters only where they look like a word (`Learned.wordLike`).

## How uses fade

Each reading keeps its uses twice: `recent` halves every 3 days, `lasting` every 90 days. What
counts is `F = 0.35 · recent + 0.65 · lasting`, both faded to now. Fading is worked out when a
reading is read or chosen; nothing runs in the background. A file from before these members gets
`lasting = 3.54 · min(count, 3)`, so a reading that led keeps its place.

## How candidates move

Costs are 500 units per nat (`cost = −500 · ln p`), lower is better.

1. The pieces of a longer candidate take off what their own uses are worth, at most 2500 each and
   3000 together, and what the person demoted is added. This belongs to every candidate that
   shares the piece.
2. The likelihood `P` of each candidate in the list is taken from the costs of step 1.
3. A candidate whose whole input was chosen before gets `500 · ln(1 + F / (K · P))` off, with
   `K = 1.9` (`UseBonus`).

Ordering by the reduced cost is ordering by `(F + K · P) / (all uses + K)`. The bonus shrinks as `P`
grows, so what the pieces already gained is not gained again, and no cap is needed: two deliberate
choices put a reading first, one choice does so only where the engines were not sure themselves. A
pinned reading leads whatever was used and a blocked one is never offered.

What the person writes most (`LanguageUse`) moves the costs before step 2, so there too the bonus is
smaller for a reading that already gained from it.

## Mistakes

When the whole text of a commit is deleted right after it, the same letters are typed again and
another reading is chosen, what the wrong one learned is taken back, half of its older uses are left,
the pair it formed with the word before is forgotten once, and the new choice counts 2.0
(`Corrections`). Deleting a part, deleting more, another key in between or another word teach nothing.

The mistaken commit keeps the exact pair it taught. A correction removes that one use
before checking whether the replacement still follows the original preceding word.

## Next words

The words offered are only those the person typed next before. A key or another field clears them,
and nothing is offered where predictions or learning are off.

A pair is learned only when the new word stands right after the last one in the field
(`NextWordTable.follows`): punctuation, a line break, a moved cursor or another field between them
break it. The table is read and written on its own thread, changes together two seconds after the
first, and is sealed with the learned readings' key while `privacy.learned_encrypted` is on.

Each commit records what it did to the table (`NextWordStep`: the pair it added and the word before
it). When backspace brings the commit back, exactly that one use goes and the word before it is the
previous word again; earlier uses of the pair stay. Nothing is learned from a commit the field
refused (`FieldEdits`).

## Where nothing is learned

Incognito (for all apps or for one), sensitive fields, fields that ask for no personalized learning,
before the first unlock, and fields whose hint names a secret (`Fields.guarded`: a card number, a
verification code, a password in a plain text box). The history is not used for ranking there either.
Codes can still be pasted into a guarded field.

Privacy → Clear learning data deletes the readings, the next words, damaged files set aside earlier
and the backup kept to undo a restore. Every store answers whether its files are gone or rewritten;
the answers are joined on a background thread and any failure is reported, so the settings never
claim a clear that did not reach the disk. Deleting one reading joins the reading, the context
profile and the samples the same way.

## Checks

- `MixedLearningTest`, `CorrectionsTest`, `PredictionsTest`, `FieldsTest`, `CandidatesTest`; on the
  engine's side `session_test.cc` (T10).
- `build/host/mixed/kotomo_mixed_corpus . --learn all` runs the corpus's Mixed inputs through the real
  engines: every whole-input candidate at places 2, 3 and 6 must be first after two taps, and what was
  learned on the other lines must break none. On 2026-12-26: 284 choices, all first within two taps
  (85 after one), none of 115 lines broken.
- Not measured: any phone, and accuracy with a real person's history.

## Not there yet

Learned words are not found by abbreviated pinyin or inside a longer sentence unless the engines know
them; commits one after another are not joined into a word by themselves; the word before, and the
app, do not change the order.

## Context choices

With context order on, only confirmed picks with surrounding text train Mitsu. Private fields
neither train nor use it. The profile holds spelling, alternatives and feature weights, including
hashed cues. Raw surrounding text stays in memory. The least recently used spelling leaves at 224.
The profile keeps recency order in an AES-GCM sealed file in noBackupFilesDir (Android Keystore,
KLRN v1). It never falls back to plaintext or enters exports. Clear learning data removes it.
Deleting a learned word also removes the comparison groups that contain it.

## Personal neural ranker

Enable personal training under Candidate bar with context order on. Both switches are required.
The phone stores up to 50,000 comparisons from successful explicit picks in ordinary text fields.
Only hashed features of the spelling, language, candidates and adjacent characters plus order and
sequence numbers enter encrypted pages. These features are private, not anonymous. No raw editor
text, export, sync, network access or learning from protected fields. Turning training off pauses
collection, inference and jobs. Clear learning data deletes samples, weights and rollback state.
Deleting a word removes its comparisons and invalidates affected models.

Android schedules daily work while charging and idle, subject to battery temperature and system
thermal limits. Training starts at 100 comparisons and requires 25 new choices after evaluation.
A 16-dimensional embedding network learns pairwise preferences. The newest fifth of new examples
is held out. A candidate model must beat the displayed order and current model on these comparisons.
Only previously observed pairs within one candidate group can change order. Rollback restores the
previous weights or returns to Mitsu. Reboots require the app or keyboard to reschedule the job.
