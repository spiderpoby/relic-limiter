package com.omar.relic;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings. Everything already has a sensible default, so you never have to touch the file.
 * File location after the first launch: config/relic_limiter-common.toml
 */
public final class RelicConfig {
    public static final ForgeConfigSpec SPEC;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> RESTRICTED_ITEMS;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> LOCKED_ITEMS;
    private static final ForgeConfigSpec.BooleanValue LOCK_IN_INVENTORY;
    private static final ForgeConfigSpec.BooleanValue DROP_ON_ANY_DEATH;
    private static final ForgeConfigSpec.BooleanValue PLAY_SOUND;
    private static final ForgeConfigSpec.IntValue BLACK_SUN_USES;
    private static final ForgeConfigSpec.IntValue RAILGUN_SHOTS;
    private static final ForgeConfigSpec.DoubleValue TYPICAL_MIN_HOURS;
    private static final ForgeConfigSpec.DoubleValue TYPICAL_MAX_HOURS;
    private static final ForgeConfigSpec.DoubleValue SHORT_CHANCE;
    private static final ForgeConfigSpec.DoubleValue LONG_CHANCE;
    private static final ForgeConfigSpec.DoubleValue SHORTEST_MINUTES;
    private static final ForgeConfigSpec.DoubleValue LONGEST_HOURS;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.push("relics");
        RESTRICTED_ITEMS = builder
                .comment("Items that can only exist once per world. Use full item IDs (modid:item_name).",
                        "The first copy that appears claims the relic; its Relic Brass Workbench recipe is then",
                        "switched off for that world. Admins can undo a claim with /relic reset.")
                .defineListAllowEmpty("restricted_items",
                        List.of("godwand:god_wand", "blacksun:staff", "orbital_railgun:orbital_railgun"),
                        o -> o instanceof String);
        builder.pop();

        builder.push("rules");
        LOCK_IN_INVENTORY = builder
                .comment("If true, the locked relics below cannot be dropped or tossed by survival players.")
                .define("lock_in_inventory", true);
        LOCKED_ITEMS = builder
                .comment("Relics that are locked into the owner's inventory when lock_in_inventory is true.")
                .defineListAllowEmpty("locked_items",
                        List.of("godwand:god_wand", "blacksun:staff"),
                        o -> o instanceof String);
        DROP_ON_ANY_DEATH = builder
                .comment("false (default): a relic only changes hands when another PLAYER kills its holder",
                        "(mob, lava and fall deaths leave it with the holder, which fits Keep Inventory).",
                        "true: a relic also drops where its holder dies to anything. Use this for plain survival.")
                .define("drop_on_any_death", false);
        PLAY_SOUND = builder
                .comment("Play a sound for everyone when a relic is first forged.")
                .define("play_forge_sound", true);
        builder.pop();

        builder.push("limits");
        BLACK_SUN_USES = builder
                .comment("How many times the Black Sun can be cast before it disappears. (The admin menu can change this per world.)")
                .defineInRange("black_sun_uses", 2, 1, 64);
        RAILGUN_SHOTS = builder
                .comment("How many shots the world's Orbital Railgun gets in total. (The admin menu can change this per world.)")
                .defineInRange("railgun_shots", 1, 1, 64);
        builder.comment("After the Black Sun is used up, its recipe stays locked for a random REAL-WORLD wait.",
                "Most waits land between typical_min and typical_max hours; short_chance / long_chance are the odds",
                "of a surprise very short (down to shortest_minutes) or very long (up to longest_hours) wait.");
        TYPICAL_MIN_HOURS = builder.defineInRange("black_sun_typical_wait_min_hours", 10.0, 0.0, 10000.0);
        TYPICAL_MAX_HOURS = builder.defineInRange("black_sun_typical_wait_max_hours", 30.0, 0.0, 10000.0);
        SHORT_CHANCE = builder.defineInRange("black_sun_short_wait_chance", 0.12, 0.0, 0.5);
        LONG_CHANCE = builder.defineInRange("black_sun_long_wait_chance", 0.12, 0.0, 0.5);
        SHORTEST_MINUTES = builder.defineInRange("black_sun_shortest_wait_minutes", 1.0, 0.0, 100000.0);
        LONGEST_HOURS = builder.defineInRange("black_sun_longest_wait_hours", 48.0, 0.0, 100000.0);
        builder.pop();

        SPEC = builder.build();
    }

    private RelicConfig() {
    }

    /** All configured relics that really exist in the game, in config order. */
    public static Map<ResourceLocation, Item> restricted() {
        Map<ResourceLocation, Item> out = new LinkedHashMap<>();
        List<? extends String> raw;
        try {
            raw = RESTRICTED_ITEMS.get();
        } catch (IllegalStateException notLoadedYet) {
            return out;
        }
        for (String s : raw) {
            ResourceLocation id = ResourceLocation.tryParse(s);
            if (id != null && ForgeRegistries.ITEMS.containsKey(id)) {
                out.put(id, ForgeRegistries.ITEMS.getValue(id));
            }
        }
        return out;
    }

    public static boolean isLocked(ResourceLocation id) {
        try {
            return LOCKED_ITEMS.get().contains(id.toString());
        } catch (IllegalStateException notLoadedYet) {
            return false;
        }
    }

    public static boolean lockInInventory() {
        try {
            return LOCK_IN_INVENTORY.get();
        } catch (IllegalStateException notLoadedYet) {
            return true;
        }
    }

    public static boolean dropOnAnyDeath() {
        try {
            return DROP_ON_ANY_DEATH.get();
        } catch (IllegalStateException notLoadedYet) {
            return false;
        }
    }

    public static boolean playSound() {
        try {
            return PLAY_SOUND.get();
        } catch (IllegalStateException notLoadedYet) {
            return true;
        }
    }

    public static int blackSunUses() {
        try {
            return BLACK_SUN_USES.get();
        } catch (IllegalStateException notLoadedYet) {
            return 2;
        }
    }

    public static int railgunShots() {
        try {
            return RAILGUN_SHOTS.get();
        } catch (IllegalStateException notLoadedYet) {
            return 1;
        }
    }

    public static double typicalMinHours() {
        try {
            return TYPICAL_MIN_HOURS.get();
        } catch (IllegalStateException notLoadedYet) {
            return 10.0;
        }
    }

    public static double typicalMaxHours() {
        try {
            return Math.max(TYPICAL_MAX_HOURS.get(), typicalMinHours());
        } catch (IllegalStateException notLoadedYet) {
            return 30.0;
        }
    }

    public static double shortChance() {
        try {
            return SHORT_CHANCE.get();
        } catch (IllegalStateException notLoadedYet) {
            return 0.12;
        }
    }

    public static double longChance() {
        try {
            return LONG_CHANCE.get();
        } catch (IllegalStateException notLoadedYet) {
            return 0.12;
        }
    }

    public static double shortestMinutes() {
        try {
            return SHORTEST_MINUTES.get();
        } catch (IllegalStateException notLoadedYet) {
            return 1.0;
        }
    }

    public static double longestHours() {
        try {
            return Math.max(LONGEST_HOURS.get(), typicalMaxHours());
        } catch (IllegalStateException notLoadedYet) {
            return 48.0;
        }
    }

    /** Logs a warning for typos or items from mods that are not installed. */
    public static void warnAboutUnknownItems() {
        List<? extends String> raw;
        try {
            raw = RESTRICTED_ITEMS.get();
        } catch (IllegalStateException notLoadedYet) {
            return;
        }
        for (String s : raw) {
            ResourceLocation id = ResourceLocation.tryParse(s);
            if (id == null || !ForgeRegistries.ITEMS.containsKey(id)) {
                RelicLimiterMod.LOGGER.warn("[Relic Limiter] '{}' in the config is not a known item and will be ignored.", s);
            }
        }
    }
}
