# Puffish → PMMO XP exchange module (ivrm-web #2563 S2)

Server-side hook that converts surplus Puffish Skills points into PMMO XP,
driven by the whitelist agent in ivrm-web over RCON. The member-facing
request queue, rate settings and lifecycle live in the API (S1, ivrm-web
#2562); this module only executes one claimed exchange inside the game.

## Enablement

- `IVRM_EXCHANGE_ENABLED=true` (or system property `ivrm.exchange.enabled`),
  default **off**.
- Requires both companion mods at runtime: `puffish_skills` and `pmmo`.
  If either is missing the module stays disabled with an info log.
- The API-side flag `MINECRAFT_PUFFISH_PMMO_EXCHANGE_ENABLED` remains the
  primary gate (S4, ivrm-web #2565 covers production enablement, deployment
  of the rebuilt bridge jar and the live end-to-end check).

## Commands (gamemaster permission; RCON qualifies)

```
ivrmexchange execute <exchangeId> <uuid> <username> <category> <points> <skill> <xpAmount> <paramsHash>
ivrmexchange status  <exchangeId> <paramsHash>
ivrmexchange balance <uuid> <username>
```

All three answer with exactly one machine-readable line:

```
IVRM_EXCHANGE {"exchangeId":"...","paramsHash":"...","status":"completed","puffishBalance":12,"errorCode":null,"errorMessage":null}
IVRM_EXCHANGE {"status":"balance","username":"...","balances":{"combat":12,"mining":3},"errorCode":null}
```

`balance` (ivrm-web #2686) is the read-only query behind the portal's
balance display: it resolves the player (offline or identity mismatch
answer without any balance), reads `Category.getPointsLeft` per
category, and never deducts, grants or writes the journal. The agent
asks it for online players on its sync cycle and reports the values to
the API, which stores them as timestamped snapshots.

- `paramsHash` is SHA-256 over the canonical JSON tuple
  `[id, uuidHex, username, category, points, skill, xpAmount]`, computed
  identically by the agent (`hashExchangeParams`) and by
  `ExchangeParams.paramsHash` — a mismatch fails closed before anything runs.
- Categories are `combat` / `mining`; the destination must be one of the
  24 PMMO skills; `xpAmount` must equal `points × rate` for some rate in
  `1..1_000_000` (the rate itself is snapshotted by the API, not known here).

## Execution semantics

All steps run on the server thread, in one command invocation:

1. A `processing` record is written to the journal and persisted **before**
   any game state is touched.
2. The player must be online with matching UUID + name.
3. The balance check uses Puffish `Category.getPointsLeft`
   (total − spent). Points already spent on unlocks are never convertible.
   A shortfall fails without deducting.
4. Deduction is booked under the dedicated point source
   `ivrm_player_bridge:puffish_pmmo_exchange`, then PMMO XP is granted via
   `APIUtils.addXp` and verified by an XP read-back delta.
5. If the grant fails or cannot be verified, the deduction is restored to
   the same source and the outcome is `refunded`. If the restore also
   fails, the record stays `processing`.

Re-executing a known exchange id never converts twice: terminal records
replay as recorded, and a `processing` record is reported as `processing`
(unknown outcome — manual reconciliation, never an automatic retry or
refund). `status` answers from the journal only.

## Journal

`config/ivrm/exchange/journal.json` in the game directory: one record per
exchange id (`status`, `paramsHash`, `puffishBalance`, error fields).
Writes are staged to a sibling temp file and renamed atomically.

## API verification notes

The Puffish / PMMO signatures used (`SkillsAPI.getCategory`,
`Category.getPointsLeft/addPoints`, `APIUtils.addXp/getXp`) were verified
against the production jars by bytecode inspection:

- `puffish_skills-0.17.3-26.1-neoforge.jar` — sha256
  `def5d37ba6fcc886b94734d9ce030b8c8dc7c0c82088bdbd0f7741409eb98eaf`
- `pmmo-26.1.2-2.8.36.jar` — sha256
  `4ef75e308d5e02e3b815e1bcf6752f466526e831a4c4009b0e7cff2b82c9b205`
