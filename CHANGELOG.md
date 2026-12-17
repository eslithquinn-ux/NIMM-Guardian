# Changelog
## 0.3.0-alpha
- Breeding-only pastures: regular pastures without a breeding pair (Ditto + mon, or male + female sharing an egg group, max 2 mons by default) count as farming. The owner gets a private warning naming the rule; staff are notified after 3 warnings. Config: pastures.breedingOnly, breedingMaxPokemon, ruleNumber, farmingWarningMessage.
- Pasture placements (regular and virtual) are logged to history and the Discord webhook.
- GUI pasture browser: every loaded pasture with owner, contents (species, gender, level, shiny), breeding/farming/virtual, click to teleport. /guardian pastures lists farming pastures with [TP].

## 0.2.4-alpha
- Player names everywhere: GUI, commands, history and reports show names instead of UUIDs; state.json gets a "names" map (uuid -> name) at the top. /guardian player also finds offline players by name.

## 0.2.3-alpha
- Pasture grace period is now in minutes: pastures.graceMinutes, default 30 (was graceHours = 48).

## 0.2.2-alpha
- Virtual Pastures (VirtualLoot) no longer count toward the pasture limit (they spawn no entities and keep loot inside the block). Shown separately in /guardian pastures. Config: pastures.countVirtualPastures.

## 0.2.1-alpha
- Fix: server crash on first scan when another mod's block-entity ticker reports no position (NullPointerException in WorldScanner).
- Hardening: every Guardian tick and event handler is now wrapped; errors are logged and never crash the server. After 20 errors Guardian pauses itself (/guardian resume).

## 0.2.0-alpha
- Clickable chest dashboard (/guardian) and clickable chat buttons with [TP].
- Block-entity timing (/guardian profile, plus 8 s automatically every 15 min) via NeoForge's TimeTracker.
- Lag notices: the placer of an expensive Create funnel/chute/hopper gets a persistent boss bar and click-to-copy coordinates until it's fixed.
- Warnings for sent-out Pokémon left far from their owner; recall to party after grace (warn-only in alpha).
## 0.1.0-alpha
- First alpha: monitoring, budgeted scans, health states, reversible intervention ladder, entity cleanup with protection rules, item-pile trimming, pasture warnings with verified warn-only recall, mob farm detection, Discord webhook, /guardian commands. Dry-run on by default.
