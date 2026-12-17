package de.nimmerland.guardian;

import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Server config: world/serverconfig/nimmerland_guardian-server.toml */
public final class GuardianConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue DRY_RUN;
    public static final ModConfigSpec.IntValue SCAN_BUDGET_MICROS;
    public static final ModConfigSpec.IntValue SCAN_INTERVAL_HEALTHY_S;
    public static final ModConfigSpec.IntValue SCAN_INTERVAL_STRESSED_S;
    public static final ModConfigSpec.IntValue MAX_ENTITIES_PER_SCAN;

    public static final ModConfigSpec.DoubleValue ELEVATED_MSPT, STRESSED_MSPT, CRITICAL_MSPT;
    public static final ModConfigSpec.IntValue ESCALATE_SECONDS, RECOVER_SECONDS;

    public static final ModConfigSpec.BooleanValue INTERVENTIONS_ENABLED;
    public static final ModConfigSpec.IntValue VERIFY_DELAY_S, RESTORE_AFTER_HEALTHY_S;
    public static final ModConfigSpec.BooleanValue ALLOW_SIM_DISTANCE;
    public static final ModConfigSpec.IntValue MIN_SIM_DISTANCE;

    public static final ModConfigSpec.BooleanValue CLEANUP_ENABLED;
    public static final ModConfigSpec.IntValue ITEM_MIN_AGE_S;
    public static final ModConfigSpec.BooleanValue CLEAN_XP;
    public static final ModConfigSpec.BooleanValue CLEAN_WILD_POKEMON;
    public static final ModConfigSpec.IntValue CHUNK_ENTITY_HOTSPOT;
    public static final ModConfigSpec.IntValue MAX_REMOVALS_PER_RUN;
    public static final ModConfigSpec.IntValue PILE_ITEMS_PER_CHUNK, PILE_KEEP_ITEMS;
    public static final ModConfigSpec.IntValue PLAYER_SAFE_RADIUS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> PROTECTED_TYPES;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> CLEANABLE_MOBS;

    public static final ModConfigSpec.BooleanValue PASTURE_ENABLED;
    public static final ModConfigSpec.IntValue PASTURE_MAX_PER_PLAYER;
    public static final ModConfigSpec.IntValue PASTURE_OWNER_OFFLINE_DAYS;
    public static final ModConfigSpec.IntValue PASTURE_GRACE_MIN;
    public static final ModConfigSpec.BooleanValue PASTURE_RECALL_ENABLED, PASTURE_COUNT_VIRTUAL;
    public static final ModConfigSpec.ConfigValue<String> PASTURE_WARNING;
    public static final ModConfigSpec.BooleanValue PASTURE_BREEDING_ONLY, PASTURE_LOG_PLACEMENTS, PASTURE_DITTO_PAIR;
    public static final ModConfigSpec.IntValue PASTURE_BREEDING_MAX, PASTURE_FARM_COOLDOWN_H, PASTURE_FARM_REPORT_AFTER;
    public static final ModConfigSpec.ConfigValue<String> PASTURE_RULE, PASTURE_FARM_WARNING;

    public static final ModConfigSpec.BooleanValue FARM_ENABLED;
    public static final ModConfigSpec.IntValue FARM_DEATHS_PER_WINDOW;
    public static final ModConfigSpec.IntValue FARM_WINDOW_S;
    public static final ModConfigSpec.IntValue FARM_WARN_COOLDOWN_H;
    public static final ModConfigSpec.IntValue FARM_REPORT_AFTER;
    public static final ModConfigSpec.ConfigValue<String> FARM_WARNING;

    public static final ModConfigSpec.ConfigValue<String> DISCORD_WEBHOOK;
    public static final ModConfigSpec.BooleanValue NOTICES_ENABLED;
    public static final ModConfigSpec.IntValue NOTICE_MICROS, NOTICE_RECHECK_MIN, NOTICE_REMIND_MIN;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> NOTICE_BLOCKS;
    public static final ModConfigSpec.ConfigValue<String> NOTICE_FIX_HINT;
    public static final ModConfigSpec.BooleanValue LEFTOUT_ENABLED, LEFTOUT_RECALL_ENABLED;
    public static final ModConfigSpec.IntValue LEFTOUT_DISTANCE, LEFTOUT_WARN_MIN, LEFTOUT_GRACE_MIN;
    public static final ModConfigSpec.ConfigValue<String> LEFTOUT_WARNING;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXEMPT_PLAYERS;
    public static final ModConfigSpec.BooleanValue TOOLS_ENABLED, TOOLS_DISCORD;
    public static final ModConfigSpec.IntValue TOOLS_DISCORD_BATCH_S;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> TOOLS_NAMESPACES, TOOLS_IGNORED_ACTIONS, TOOLS_DISCORD_ACTIONS;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("general");
        DRY_RUN = b.comment("Log and report actions without changing anything. Alpha default: true.").define("dryRun", true);
        SCAN_BUDGET_MICROS = b.comment("Max time per tick Guardian may spend on scans (microseconds).").defineInRange("scanBudgetMicros", 1500, 100, 20000);
        SCAN_INTERVAL_HEALTHY_S = b.defineInRange("scanIntervalHealthySeconds", 120, 10, 3600);
        SCAN_INTERVAL_STRESSED_S = b.defineInRange("scanIntervalStressedSeconds", 15, 5, 600);
        MAX_ENTITIES_PER_SCAN = b.defineInRange("maxEntitiesPerScan", 60000, 1000, 1000000);
        EXEMPT_PLAYERS = b.comment("Player names or UUIDs never warned or recalled.").defineListAllowEmpty("exemptPlayers", List.of(), () -> "", o -> o instanceof String);
        DISCORD_WEBHOOK = b.comment("Optional Discord webhook URL for reports. Empty = off.").define("discordWebhook", "");
        b.pop();

        b.push("health");
        ELEVATED_MSPT = b.defineInRange("elevatedMspt", 40.0, 1, 1000);
        STRESSED_MSPT = b.defineInRange("stressedMspt", 50.0, 1, 1000);
        CRITICAL_MSPT = b.defineInRange("criticalMspt", 80.0, 1, 1000);
        ESCALATE_SECONDS = b.defineInRange("escalateSeconds", 10, 1, 600);
        RECOVER_SECONDS = b.defineInRange("recoverSeconds", 30, 1, 3600);
        b.pop();

        b.push("interventions");
        INTERVENTIONS_ENABLED = b.define("enabled", true);
        VERIFY_DELAY_S = b.comment("Seconds between intervention steps; each step is checked before the next.").defineInRange("verifyDelaySeconds", 60, 10, 3600);
        RESTORE_AFTER_HEALTHY_S = b.defineInRange("restoreAfterHealthySeconds", 300, 30, 86400);
        ALLOW_SIM_DISTANCE = b.comment("Temporarily lower simulation distance under stress (restored on recovery).").define("allowSimulationDistance", true);
        MIN_SIM_DISTANCE = b.defineInRange("minSimulationDistance", 6, 3, 32);
        b.pop();

        b.push("cleanup");
        CLEANUP_ENABLED = b.define("enabled", true);
        ITEM_MIN_AGE_S = b.defineInRange("itemMinAgeSeconds", 120, 10, 300);
        CLEAN_XP = b.define("cleanXpOrbs", true);
        CLEAN_WILD_POKEMON = b.comment("Remove wild, non-rare, idle Pokémon in hotspot chunks far from players.").define("cleanWildPokemon", false);
        CHUNK_ENTITY_HOTSPOT = b.comment("Entities in one chunk that make it a hotspot.").defineInRange("hotspotEntitiesPerChunk", 120, 10, 10000);
        MAX_REMOVALS_PER_RUN = b.defineInRange("maxRemovalsPerRun", 2000, 1, 100000);
        PILE_ITEMS_PER_CHUNK = b.comment("Dropped items in one chunk that count as an item pile (e.g. pasture loot in a force-loaded chunk). Piles are trimmed on every scan, even when the server is healthy. 0 = off.").defineInRange("itemPileThreshold", 400, 0, 100000);
        PILE_KEEP_ITEMS = b.comment("Items left in a pile chunk after trimming. Age is ignored here, because items in non-ticking chunks never age.").defineInRange("itemPileKeep", 100, 0, 100000);
        PLAYER_SAFE_RADIUS = b.comment("Mobs/Pokémon within this many blocks of a player are never removed.").defineInRange("playerSafeRadius", 32, 0, 256);
        PROTECTED_TYPES = b.defineListAllowEmpty("protectedTypes", List.of("minecraft:villager", "minecraft:wandering_trader", "minecraft:iron_golem", "minecraft:armor_stand", "minecraft:item_frame", "minecraft:glow_item_frame", "minecraft:painting", "minecraft:allay"), () -> "", o -> o instanceof String);
        CLEANABLE_MOBS = b.comment("Mob types removable from hotspot chunks when not persistent, named, owned or near players.").defineListAllowEmpty("cleanableMobTypes", List.of("minecraft:zombie", "minecraft:skeleton", "minecraft:creeper", "minecraft:spider", "minecraft:zombified_piglin", "minecraft:slime", "minecraft:magma_cube", "minecraft:drowned", "minecraft:husk", "minecraft:stray"), () -> "", o -> o instanceof String);
        b.pop();

        b.push("pastures");
        PASTURE_ENABLED = b.define("enabled", true);
        PASTURE_MAX_PER_PLAYER = b.comment("Max pastured Pokémon per player across loaded pastures.").defineInRange("maxPasturedPerPlayer", 16, 1, 1000);
        PASTURE_OWNER_OFFLINE_DAYS = b.comment("Pastured Pokémon of owners offline this long count as inactive.").defineInRange("ownerOfflineDays", 7, 1, 365);
        PASTURE_GRACE_MIN = b.comment("Minutes between the first warning and the automatic recall (only if recallEnabled).").defineInRange("graceMinutes", 30, 5, 43200);
        PASTURE_COUNT_VIRTUAL = b.comment("Count Virtual Pastures (virtualloot:virtual_pasture) toward the limit. They spawn no Pokémon entities and keep loot inside the block, so they are cheap; off by default.").define("countVirtualPastures", false);
        PASTURE_RECALL_ENABLED = b.comment("Actually recall after the grace period. Off in alpha: warn-only even with dryRun=false.").define("recallEnabled", false);
        PASTURE_BREEDING_ONLY = b.comment("Regular pastures are for breeding only; farming must use Virtual Pastures. Owners of farming pastures get warned.").define("breedingOnly", true);
        PASTURE_BREEDING_MAX = b.comment("Max Pokémon in a regular pasture that still counts as breeding (needs a breeding pair: Ditto + mon, or male + female sharing an egg group).").defineInRange("breedingMaxPokemon", 2, 2, 16);
        PASTURE_DITTO_PAIR = b.comment("Count two Dittos as a breeding pair (only if your breeding mod makes eggs from Ditto + Ditto).").define("dittoPairCountsAsBreeding", true);
        PASTURE_RULE = b.comment("Rule number shown in the warning.").define("ruleNumber", "06");
        PASTURE_FARM_WARNING = b.define("farmingWarningMessage", "Your pasture at %pos% looks like a farm (%count% Pokémon, no breeding pair). Rule %rule%: regular pastures are for breeding only - please use a Virtual Pasture for farming. Staff will be notified if this continues.");
        PASTURE_FARM_COOLDOWN_H = b.comment("Hours between farming warnings for the same player (one warning covers all their farming pastures).").defineInRange("farmingWarnCooldownHours", 6, 1, 720);
        PASTURE_FARM_REPORT_AFTER = b.comment("Notify staff (at most once per player per day) after this many farming warnings for the same player.").defineInRange("farmingReportAfterWarnings", 3, 1, 100);
        PASTURE_LOG_PLACEMENTS = b.comment("Log every placed pasture (history, staff, Discord webhook).").define("logPlacements", true);
        PASTURE_WARNING = b.define("warningMessage", "Nimmerland rules: you have %count% Pokémon pastured (limit %limit%) or pastures left inactive. Please unpasture some; after %grace% minutes they are returned to your PC automatically.");
        b.pop();

        b.push("mobFarms");
        FARM_ENABLED = b.define("enabled", true);
        FARM_DEATHS_PER_WINDOW = b.comment("Non-player-caused hostile deaths in one chunk per window that flag a farm.").defineInRange("deathsPerWindow", 120, 10, 100000);
        FARM_WINDOW_S = b.defineInRange("windowSeconds", 300, 30, 3600);
        FARM_WARN_COOLDOWN_H = b.defineInRange("warnCooldownHours", 24, 1, 720);
        FARM_REPORT_AFTER = b.comment("Report to staff after this many warnings for the same area.").defineInRange("reportAfterWarnings", 3, 1, 100);
        FARM_WARNING = b.define("warningMessage", "Nimmerland rules: a mob farm near %pos% is causing lag. Please switch to Easy Mob Farms instead. Structures are never destroyed by Guardian.");
        b.pop();

        b.push("lagNotices");
        NOTICES_ENABLED = b.comment("Show placers of expensive tracked blocks a boss bar + chat notice until fixed. Messages only; never changes the world (works in dry-run too).").define("enabled", true);
        NOTICE_MICROS = b.comment("Cost per tick of ONE block that triggers a notice, in microseconds (1000 = 1 ms = 2% of the tick budget).").defineInRange("thresholdMicros", 1000, 50, 50000);
        NOTICE_BLOCKS = b.comment("Block ids (with * wildcards) whose placer is recorded and can get notices.").defineListAllowEmpty("trackedBlocks", List.of("create:*funnel*", "create:*chute*", "minecraft:hopper"), () -> "", o -> o instanceof String);
        NOTICE_RECHECK_MIN = b.comment("Minutes between automatic 8-second block-entity timing runs (finds new problems and clears fixed ones).").defineInRange("autoProfileMinutes", 15, 5, 1440);
        NOTICE_REMIND_MIN = b.comment("Minutes between chat reminders to an online player with an open notice.").defineInRange("chatReminderMinutes", 15, 1, 1440);
        NOTICE_FIX_HINT = b.define("fixHint", "Please put a filter on it, slow it down, or let it pull from a single container instead of a whole storage network.");
        b.pop();

        b.push("pokemonLeftOut");
        LEFTOUT_ENABLED = b.comment("Warn owners whose sent-out Pokémon (not pastured) stay far from them.").define("enabled", true);
        LEFTOUT_DISTANCE = b.comment("Blocks between owner and Pokémon that count as 'left out' (other dimension/offline always counts).").defineInRange("distance", 96, 16, 10000);
        LEFTOUT_WARN_MIN = b.comment("Minutes left out before the owner is warned.").defineInRange("warnAfterMinutes", 15, 1, 1440);
        LEFTOUT_GRACE_MIN = b.comment("Minutes after the warning before it is recalled to the party.").defineInRange("graceMinutes", 30, 1, 10080);
        LEFTOUT_RECALL_ENABLED = b.comment("Actually recall after the grace period. Off in alpha: warn-only.").define("recallEnabled", false);
        LEFTOUT_WARNING = b.define("warningMessage", "Your %pokemon% is still out at %pos% while you're away. Please recall it - it will be returned to your party automatically in %grace% minutes.");
        b.pop();

        b.push("toolTracker");
        TOOLS_ENABLED = b.comment("Track who holds items of the mods below and what they do with them (read-only; never blocks or changes anything).").define("enabled", true);
        TOOLS_NAMESPACES = b.comment("Mod ids whose items and network actions are tracked.").defineListAllowEmpty("mods", List.of("create_aeronautics_toolgun"), () -> "", o -> o instanceof String);
        TOOLS_IGNORED_ACTIONS = b.comment("Network actions not recorded at all (* wildcards). These fire many times per second while aiming or dragging.").defineListAllowEmpty("ignoredActions",
                List.of("adjust_*", "move_sublevel_point", "magnetic_gun_adjust_distance", "magnetic_gun_rotate", "magnetic_gun_precision", "load_sublevel_chunk", "request_query_vehicle_preview", "request_portable_structure_printer_state", "sync_*"), () -> "", o -> o instanceof String);
        TOOLS_DISCORD = b.comment("Post tool actions to the Discord webhook (general.discordWebhook).").define("discordLog", true);
        TOOLS_DISCORD_ACTIONS = b.comment("Actions that go to Discord (* wildcards). All recorded actions always go to logs/guardian-tools.log and the GUI. item_gained = player got a tracked item, use_item = right-click with one.").defineListAllowEmpty("discordActions",
                List.of("item_gained", "save_sublevel", "load_sublevel", "delete_sublevel", "weld_sublevels", "finish_simple_weld", "disconnect_sublevel", "finish_translate_sublevel", "finish_rotate_sublevel",
                        "toggle_sublevel_collision", "query_vehicle_action", "magnetic_gun_start", "magnetic_gun_launch", "magnetic_gun_freeze", "print_portable_structure_printer", "use_item"), () -> "", o -> o instanceof String);
        TOOLS_DISCORD_BATCH_S = b.comment("Seconds between Discord posts; actions in between are sent together in one message.").defineInRange("discordBatchSeconds", 30, 5, 3600);
        b.pop();

        SPEC = b.build();
    }

    private GuardianConfig() {}
}
