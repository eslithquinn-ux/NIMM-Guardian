<div align="center">

# Nimm Guardian

Monitor server performance, investigate lag and preview rule enforcement on Nimmerland SMP.

`Minecraft 1.21.1` · `NeoForge 21.1.x` · `Server only`

[**Install**](#install) · [**Features**](#features) · [**Commands**](#commands) · [**Configuration**](#configuration) · [**Performance**](#performance)

</div>

> [!TIP]
> **Dry run is on by default.** Review Guardian’s reports before enabling enforcement. Install Cobblemon 1.8.4+ to enable the optional pasture and Pokémon features.

Guardian spreads scans across ticks and measures block entities in short bursts. It uses two JSON files for storage and requires no database, mixins or client installation.

Guardian leaves builds and owned Pokémon intact. It does not force garbage collection or restart the server. It logs internal errors and pauses after 20 errors.

## Install
1. Put `nimmerland-guardian-<version>.jar` in the server's `mods/` folder.
2. Start the server. The config is created at **`config/nimmerland_guardian-server.toml`**.
3. Dry-run is **on** by default: Guardian only reports. Go live with `/guardian dryrun false` (until restart) or `dryRun = false` in the config.

---

## Features

### Monitoring
TPS, MSPT (average, p95, 1-minute), memory, GC per minute, new chunks per minute and redstone updates per second. The tick hook costs two `nanoTime` calls; everything else runs once per second.

### World scans
Covers loaded chunks only: entities per type and chunk, ticking block entities, hoppers, loaded and force-loaded chunks, and pastures. Scans run every 120 s when healthy and every 15 s under lag, with a hard budget of 1.5 ms per tick.

### Health states and interventions
HEALTHY → ELEVATED → STRESSED → CRITICAL, with hysteresis. While the server is STRESSED, Guardian applies one step at a time and checks the effect before the next step. Everything is restored once the server has been healthy for 5 minutes.
1. Hotspot entity cleanup
2. Simulation distance −2
3. Simulation distance down to the minimum

### Entity cleanup and item piles
- **Hotspot cleanup** (only under lag): removes old items, XP orbs and listed hostile mob types in chunks with 120+ entities.
- **Always protected:** anything named, owned or tamed, leashed or mounted; protected types (villagers, golems, frames, …); anything within 32 blocks of a player; any owned, shiny, legendary, mythical, Ultra Beast, battling or busy Pokémon.
- **Item piles:** any chunk with 400+ dropped items is trimmed to 100 on every scan, ignoring item age (items in non-ticking chunks never despawn). Staff get a report with the chunk, whether it's force-loaded, and which owned Pokémon are standing there.
- Chests and other block inventories are **never** touched.

### Lag notices (Create funnels, chutes, hoppers)
- Guardian records **who places** tracked blocks (`create:*funnel*`, `create:*chute*`, `minecraft:hopper`).
- Every 15 minutes it times all block entities for 8 seconds with NeoForge's built-in tracker. `/guardian profile` runs this on demand.
- If one tracked block costs ≥ 1 ms per tick, its placer gets:
  - a **red boss bar that stays on screen until the build is fixed or removed**
  - a chat message with **click-to-copy coordinates** and a fix hint, repeated every 15 minutes while they're online
- The notice clears by itself, with a thank-you, when the block is removed or measures cheap again.
- If the placer is unknown (built before Guardian), staff get a report instead.

### Pastures (Cobblemon)
- **Limit:** max 16 Pokémon pastured per player. Virtual Pastures don't count.
- **Breeding only:** a regular pasture with a breeding pair (Ditto + mon, or male + female sharing an egg group, max 2 mons) counts as **breeding**. Anything else counts as **farming**. The owner gets a private warning naming the rule (at most every 6 h per pasture), and staff are notified after 3 warnings.
- **Inactive owners:** pastured Pokémon of owners offline for 7+ days count as a violation.
- **Recall** (off by default, `recallEnabled`): after a warning and a 30-minute grace period, Pokémon are unpastured with Cobblemon's own `releasePokemon` call. Pastured Pokémon never leave their PC slot, so nothing is moved, copied or deleted. Before a recall, the UUID, owner, tether ID and PC store must all match; anything unclear is skipped and logged.
- **Placement log:** every placed pasture (regular and virtual) goes to the history and the Discord webhook.
- **Virtual Pastures** (VirtualLoot) are recognised: no entities, loot stays inside the block. They're never warned or recalled.

### Pokémon left out
Sent-out Pokémon more than 96 blocks from their owner (or with the owner offline or in another dimension) for 15 minutes: the owner gets a warning. After 30 more minutes the Pokémon goes back to its Poké Ball, but only if `recallEnabled`; it's off by default. The Pokémon never leaves its party slot, and the slot is verified before and after.

### Mob farms
Event-driven: counts hostile deaths per chunk. Above the threshold, the nearest player gets a private warning recommending Easy Mob Farms, and staff get a report after repeated warnings. Blocks are never touched.

### Tool tracker (Create Aeronautics: Toolgun)
Watches every item of the mods listed in `toolTracker.mods` (default `create_aeronautics_toolgun`: Tool Gun, Survival Tool Gun, Magnetic Gun, Creative Magnetic Gun, Portable Structure Container, Disposable Vehicle Container).
- **Who has what:** inventories and ender chests of online players are checked, two players per second. For each player Guardian keeps the items and counts, first seen, last checked, and last action. Filled containers are marked "(filled)". A new holder is posted to Discord.
- **What they do:** a read-only network tap records the toolgun's server actions with the player, tool, position and time. Recorded actions include saving and placing blueprints, deleting (including range delete), welding, disconnecting, moving, rotating, collision toggles, the vehicle list (teleport, rename, delete, recover, ghost), magnetic gun grab, launch and freeze, and the portable printer. Right-clicks with tracked items are recorded too (at most one every 10 s per item).
- **Where it goes:** every action goes to `logs/guardian-tools.log` and the GUI. Actions in `discordActions` go to the Discord webhook, batched into one message every 30 s. Deletes and launches get a ⚠️.
- **Never lags:** the tap only reads the packet id, never blocks or changes packets, and uses a bounded queue. Noisy aim and drag updates are ignored. The server drains at most 100 actions per second, and file writes are batched.

### Clickable dashboard (`/guardian`)
A chest-style GUI that works on vanilla clients and refreshes every second:
- **Health:** server health and TPS/MSPT/memory. Buttons for dry-run, pause/resume, stabilize and reload.
- **Hotspots and item piles:** click one to teleport there.
- **Overview:** top entity types and top pasture owners.
- **Tools:** block-entity timing, lag notices, history, full report and rescan.
- **Tool tracker:** the players who hold tracked tools (items, first seen, last action) and the newest 27 actions. Click any of them to teleport to the spot.
- **Pasture browser:** every loaded pasture with owner, contents (species, ♂/♀, level, ★ shiny), and whether it's breeding, farming or virtual. Click one to teleport there.

Chat output has clickable buttons, and every hotspot line has a `[TP]` button.

### Player names
The GUI, commands, history and reports show player names. `state.json` keeps a `names` map (UUID → name).

---

## Commands
All commands need permission level 3 (op).

| Command | What it does |
|---|---|
| `/guardian` or `/guardian gui` | Open the dashboard (console: status) |
| `/guardian status` | Health, TPS, MSPT, memory, GC, interventions |
| `/guardian report` | Full report per dimension, item piles, cleanup candidates |
| `/guardian hotspots` | Busiest chunks and mob death hotspots, with [TP] |
| `/guardian entities` | Top entity types |
| `/guardian tools` | Players with tracked tools and the latest actions, with [TP] |
| `/guardian tools <player>` | The last 15 tool actions of one player, with [TP] |
| `/guardian pastures` | Pasture counts per owner (+ virtual), farming pastures with [TP] |
| `/guardian player <name>` | Pastures, warnings and farm warnings for a player (works offline) |
| `/guardian profile [6-60]` | Time all block entities for N seconds (default 10) and show the costliest |
| `/guardian notices` | Open lag notices and left-out Pokémon |
| `/guardian history` | Last 15 Guardian actions |
| `/guardian stabilize` | Apply the next intervention step now and rescan |
| `/guardian dryrun [true\|false]` | Show or set dry-run (until restart) |
| `/guardian reload` | Re-read config and state |
| `/guardian pause` / `resume` | Stop/start Guardian (pause restores interventions) |
| `/guardian tp <dim> <chunk>` | Teleport to a chunk (used by the [TP] buttons) |

---

## Configuration
File: `config/nimmerland_guardian-server.toml`. Reload with `/guardian reload`.

| Section | Key | Default | Meaning |
|---|---|---|---|
| general | `dryRun` | `true` | Only log, change nothing |
| general | `scanBudgetMicros` | `1500` | Max scan time per tick (µs) |
| general | `scanIntervalHealthySeconds` / `scanIntervalStressedSeconds` | `120` / `15` | Scan frequency |
| general | `maxEntitiesPerScan` | `60000` | Entity cap per scan |
| general | `exemptPlayers` | `[]` | Names/UUIDs never warned or recalled |
| general | `discordWebhook` | `""` | Discord webhook URL for staff reports and the pasture log |
| health | `elevatedMspt` / `stressedMspt` / `criticalMspt` | `40` / `50` / `80` | Health thresholds |
| health | `escalateSeconds` / `recoverSeconds` | `10` / `30` | Hysteresis |
| interventions | `enabled`, `verifyDelaySeconds`, `restoreAfterHealthySeconds` | `true`, `60`, `300` | Intervention ladder |
| interventions | `allowSimulationDistance`, `minSimulationDistance` | `true`, `6` | Simulation distance steps |
| cleanup | `enabled`, `itemMinAgeSeconds`, `cleanXpOrbs`, `cleanWildPokemon` | `true`, `120`, `true`, `false` | Hotspot cleanup |
| cleanup | `hotspotEntitiesPerChunk`, `maxRemovalsPerRun`, `playerSafeRadius` | `120`, `2000`, `32` | Limits |
| cleanup | `itemPileThreshold`, `itemPileKeep` | `400`, `100` | Item piles |
| cleanup | `protectedTypes`, `cleanableMobTypes` | lists | Entity types |
| pastures | `enabled`, `maxPasturedPerPlayer`, `ownerOfflineDays` | `true`, `16`, `7` | Pasture limits |
| pastures | `graceMinutes`, `recallEnabled` | `30`, `false` | Recall after a warning |
| pastures | `countVirtualPastures` | `false` | Count Virtual Pastures toward the limit |
| pastures | `breedingOnly`, `breedingMaxPokemon`, `ruleNumber` | `true`, `2`, `"06"` | Breeding-only rule |
| pastures | `dittoPairCountsAsBreeding` | `true` | Two Dittos count as a breeding pair |
| pastures | `farmingWarnCooldownHours`, `farmingReportAfterWarnings` | `6`, `3` | One warning per player per cooldown; staff report max once a day |
| pastures | `logPlacements` | `true` | Log placed pastures |
| pastures | `warningMessage`, `farmingWarningMessage` | text | Messages (`%count% %limit% %grace% %pos% %rule%`) |
| mobFarms | `enabled`, `deathsPerWindow`, `windowSeconds` | `true`, `120`, `300` | Farm detection |
| mobFarms | `warnCooldownHours`, `reportAfterWarnings`, `warningMessage` | `24`, `3`, text | Warnings |
| lagNotices | `enabled`, `thresholdMicros`, `trackedBlocks` | `true`, `1000`, funnels/chutes/hoppers | Lag notices |
| lagNotices | `autoProfileMinutes`, `chatReminderMinutes`, `fixHint` | `15`, `15`, text | Timing and reminders |
| pokemonLeftOut | `enabled`, `distance`, `warnAfterMinutes` | `true`, `96`, `15` | Left-out detection |
| pokemonLeftOut | `graceMinutes`, `recallEnabled`, `warningMessage` | `30`, `false`, text | Recall to ball |
| toolTracker | `enabled`, `mods` | `true`, `["create_aeronautics_toolgun"]` | What to track |
| toolTracker | `ignoredActions` | aim/drag/sync updates | Not recorded at all |
| toolTracker | `discordLog`, `discordActions`, `discordBatchSeconds` | `true`, important actions, `30` | Discord log |

---

## Files
- `config/nimmerland-guardian/state.json`: names, last-seen times, warnings, queued messages
- `config/nimmerland-guardian/lag-notices.json`: block placers and open notices
- `config/nimmerland-guardian/tools.json`: tool holders and the last 300 tool actions
- `logs/guardian-history.log`: everything Guardian did
- `logs/guardian-tools.log`: every recorded tool action, with raw details

## Performance
- **Always on:** effectively free.
- **Scans:** ≤ 1.5 ms per tick while running.
- **Tool tracker:** a few microseconds per packet on the network thread; on the server thread, at most 2 inventory checks and 100 actions per second.
- **Block-entity timing:** 8 s every 15 min, which can add about 1–3 ms/tick on large Create bases during those seconds. Raise `autoProfileMinutes` or turn off `lagNotices` if needed.

## Building
```
gradle build
```
Requires JDK 21. The jar ends up in `build/libs/`. Unit tests run with `gradle test`.

## License
MIT. See [LICENSE](LICENSE). Changes are listed in [CHANGELOG.md](CHANGELOG.md).
