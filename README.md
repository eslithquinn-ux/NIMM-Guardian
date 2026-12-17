# Nimmerland Guardian 0.3.0-alpha

Server-side performance and rule guardian for Nimmerland SMP.
NeoForge 21.1.x / Minecraft 1.21.1. Cobblemon 1.8.4 is optional (pasture features turn on when it's present).
One jar, no extra dependencies, no client install, no database.

**Alpha: dry-run is on by default.** Guardian measures, reports and writes to its history, but it changes nothing until you set `dryRun = false`.

## Install
1. Put `nimmerland-guardian-0.1.0-alpha.jar` in the server's `mods/` folder. Clients don't need it.
2. Start the server. The config appears at `world/serverconfig/nimmerland_guardian-server.toml`.
3. Watch `/guardian report` and `logs/guardian-history.log` for a few days before you turn dry-run off.

## What it does
| Area | Behaviour |
|---|---|
| Monitoring | TPS, MSPT (avg/p95/1 min), memory, GC per minute, new chunks per minute, redstone updates per second. The tick hook costs 2 `nanoTime` calls; everything else runs once per second. |
| Scans | Loaded chunks only. Covers entities per type and chunk, ticking block entities, hoppers, loaded and force-loaded chunks, and pastures. The work is spread over ticks with a hard time budget (`scanBudgetMicros`, default 1.5 ms per tick), every 120 s when healthy and every 15 s when stressed. |
| Health | HEALTHY / ELEVATED / STRESSED / CRITICAL, with hysteresis (10 s to escalate, 30 s to recover). |
| Interventions | Applied one step at a time while STRESSED. Each step is checked after `verifyDelaySeconds` before the next one, and everything is restored once the server has been healthy for `restoreAfterHealthySeconds`. Ladder: hotspot entity cleanup, then simulation distance −2, then simulation distance down to the minimum. Guardian never forces GC and never restarts the server. |
| Entity cleanup | Only in hotspot chunks. It can remove old items, XP orbs, and *listed* hostile mob types that aren't persistent. It never removes anything named, owned or tamed, leashed, mounted, in `protectedTypes`, within `playerSafeRadius` of a player, or any owned, rare (shiny, legendary, mythical, Ultra Beast), battling or busy Pokémon. Wild Pokémon cleanup is off by default. |
| Item piles | Any chunk with ≥ `itemPileThreshold` (400) dropped items is trimmed to `itemPileKeep` (100) on every scan, even when the server is healthy. Item age is ignored here, because items in non-ticking loaded chunks never age or despawn. Staff get a report with the chunk, whether it's force-loaded, and which owned Pokémon are standing there. |
| Pastures | Counts pastured Pokémon per owner. An owner is in violation if they're over `maxPasturedPerPlayer` or have been offline longer than `ownerOfflineDays`. They get a private warning (queued until next login if they're offline). After `graceMinutes` (default 30) the Pokémon is recalled, **but only if `recallEnabled = true`** (off in alpha: warn-only). |
| Lag notices (0.2) | Guardian records who places Create funnels and chutes, and hoppers (`trackedBlocks`). Every 15 min it times all block entities for 8 s using NeoForge's built-in tracker (the same one `/neoforge tracking` uses), and staff can run `/guardian profile`. If one tracked block costs ≥ `thresholdMicros` (1 ms/tick, which is 2% of the tick budget), its placer gets a **red boss bar that stays on screen** plus a chat message with click-to-copy coordinates and a fix hint, repeated every 15 min while they're online. The notice clears by itself when the block is removed or measures cheap again. If the placer is unknown (built before Guardian), staff get the report instead. It only sends messages and never changes the world, so it also works in dry-run. |
| Pokémon left out (0.2) | Sent-out (not pastured) Pokémon that stay > `distance` blocks from their owner (or the owner is offline or in another dimension) for `warnAfterMinutes`: the owner gets a private warning. After `graceMinutes` the Pokémon is recalled to its party with Cobblemon's own recall. It never left its party slot, and the slot is verified before and after. Warn-only in alpha (`recallEnabled = false`). |
| Virtual Pastures | VirtualLoot's Virtual Pasture uses Cobblemon's pasture block entity but spawns no Pokémon and stores loot inside the block. Guardian does not count them toward the limit (`countVirtualPastures = false`) and lists them separately. |
| Breeding-only pastures (0.3) | Regular pastures may only be used for breeding. A pasture with a breeding pair (Ditto + mon, or male + female sharing an egg group) and at most `breedingMaxPokemon` (2) mons is breeding; anything else is farming. The owner gets a private warning naming rule `ruleNumber` (every 6 h per pasture); after 3 warnings staff are notified. Virtual Pastures are always fine. Every placed pasture is logged to history + Discord. The GUI has a pasture browser (contents + teleport). |
| Mob farms | Event-driven: counts hostile deaths per chunk per window. When a chunk passes the threshold, the owner gets a private warning recommending Easy Mob Farms, and staff (ops and Discord) get a report after repeated warnings. Guardian never touches blocks. |

### Pasture recall safety
A recall calls `PokemonPastureBlockEntity.releasePokemon(uuid)`, which is exactly what Cobblemon's own "unpasture" button calls. A pastured Pokémon stays in its PC slot the whole time, so recall only removes the tether. Nothing is moved, copied or deleted. Before a recall, all of these must match:
- the Pokémon UUID on the tether and on the Pokémon
- the owner on the tether and on the Pokémon
- the tether id on the tether and on the Pokémon
- the Pokémon is stored in one of the owner's PCs
- it isn't battling, busy or ridden

If anything doesn't match, the Pokémon is skipped and logged. The slot is compared before and after every recall, and any difference is logged as an ERROR.

## Clickable UI
`/guardian` (or `/guardian gui`) opens a chest-style dashboard. It's server-side, so vanilla clients can open it without installing anything:
- **Top:** server health (the color shows the state; hover for TPS, MSPT, memory, GC and active interventions).
- **Buttons:** dry-run toggle, pause/resume, stabilize now, reload config.
- **Hotspots row:** item piles (chests) and the busiest chunks. Click one to teleport there.
- **Below that:** the top entity types and the players with the most Pokémon pastured.
- **Bottom:** history, time block entities (10 s), full report in chat, open lag notices, rescan, close.

The dashboard refreshes every second while it's open, and nothing can be taken out of it. Chat output also has clickable `[Open GUI] [Report] [Hotspots] [History] [Stabilize]` buttons, and every hotspot line has a `[TP]` button.

## Commands (permission level 3)
`/guardian [gui] | profile [seconds] | notices | status | report | hotspots | entities | pastures | history | player <name> | tp <dim> <chunk> | stabilize | dryrun [true|false] | reload | pause | resume`

- `dryrun true|false` lasts until the next restart. Set `dryRun` in the config to make it permanent.
- `pause` also restores any active interventions.

## Integrations
- **Discord**: set `discordWebhook` to a webhook URL. Reports are sent async and rate-limited.
- **Spark**: when the server is stressed, `/guardian report` suggests a spark profile. Guardian doesn't profile anything itself.
- **Claims**: there's a hook (`ClaimLookup`), but no adapter yet. Mob farm owners currently fall back to the nearest player within 48 blocks.
- **Project Nimmermore**: not wired yet.

## Suggested rollout
1. Run for 2–3 days in dry-run. Read `logs/guardian-history.log`.
2. Set `dryRun = false` (item piles, cleanup and simulation distance go live).
3. After a few more days with no wrong `[warn-only] would recall` lines, consider `recallEnabled = true`.

## Known limits (alpha)
- Simulation-distance steps do nothing if your simulation distance is already at or below `minSimulationDistance` (default 6). Nimmerland runs at 3, so on Nimmerland only cleanup is active.
- Pastures are only seen in loaded chunks. That's fine, because unloaded pastures don't cost any ticks.
- Tested by unit tests and by compiling against the real NeoForge 21.1.265 and Cobblemon 1.8.4 jars. It hasn't been run on a live server yet.
