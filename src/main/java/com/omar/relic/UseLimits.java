package com.omar.relic;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Use limits for the two relics that have them.
 *
 * BLACK SUN: every cast creates one BlackSunEventEntity with the caster attached, and that is the only way
 * one gets created (read from blacksun 1.1.1). We count those. After the last use the staff disappears
 * from the caster's inventory and a random REAL-WORLD wait starts; when it ends the claim is released,
 * so the Relic Bench recipe works again.
 *
 * ORBITAL RAILGUN: every shot is put into the Railgun mod's private map ACTIVE_STRIKES and then does
 * nothing for 400 ticks (20 s) before it starts pushing and damaging (read from orbital_railgun 1.4.2).
 * We watch that map every tick: the allowed number of shots are left alone, and any extra strike is
 * removed again before it can do anything. Works for the item and for /orbitalstrike.
 */
final class UseLimits {
    static final ResourceLocation BLACK_SUN = new ResourceLocation("blacksun", "staff");
    static final ResourceLocation RAILGUN = new ResourceLocation("orbital_railgun", "orbital_railgun");

    private static final String BLACK_SUN_ENTITY = "com.blacksun.entity.BlackSunEventEntity";
    private static final String STRIKE_MANAGER = "net.tysontheember.orbitalrailgun.util.OrbitalRailgunStrikeManager";
    private static final String ACTIVE_STRIKE = STRIKE_MANAGER + "$ActiveStrike";

    private static Method casterMethod;
    private static long lastTickWallMs;

    private static boolean railTried;
    private static boolean railReady;
    private static Map<Object, Object> strikes;
    private static Field shooterField;
    private static Field keyField;
    /** Strikes we have already looked at (by identity), so each shot is counted once. */
    private static final Map<Object, Boolean> counted = new IdentityHashMap<>();
    /** The allowed strike per map key, so cancelling a same-spot second shot can put the first one back. */
    private static final Map<Object, Object> acceptedByKey = new HashMap<>();

    private UseLimits() {
    }

    // =================================================================== BLACK SUN

    static void onBlackSunCast(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || event.loadedFromDisk()) {
            return;
        }
        Entity entity = event.getEntity();
        if (!BLACK_SUN_ENTITY.equals(entity.getClass().getName())) {
            return;
        }
        MinecraftServer server = event.getLevel().getServer();
        if (server == null) {
            return;
        }
        Item item = RelicConfig.restricted().get(BLACK_SUN);
        RelicData data = RelicData.get(server);
        if (item == null || !data.isEnabled(BLACK_SUN)) {
            return;
        }
        ServerPlayer caster = findCaster(server, entity);
        if (caster == null || caster.isCreative() || caster.isSpectator()) {
            return; // admin testing and commands never use up the staff
        }
        recordBlackSunUse(server, data, caster, item);
    }

    private static ServerPlayer findCaster(MinecraftServer server, Entity entity) {
        try {
            if (casterMethod == null) {
                casterMethod = entity.getClass().getMethod("getCasterUuid");
            }
            UUID id = (UUID) casterMethod.invoke(entity);
            return id == null ? null : server.getPlayerList().getPlayer(id);
        } catch (Throwable t) {
            RelicLimiterMod.LOGGER.warn("[Relic Limiter] Could not read who cast the Black Sun.", t);
            return null;
        }
    }

    private static void recordBlackSunUse(MinecraftServer server, RelicData data, ServerPlayer caster, Item item) {
        long now = server.overworld().getGameTime();
        String name = caster.getName().getString();
        if (!data.isClaimed(BLACK_SUN)) {
            RelicLimiterMod.claim(server, data, BLACK_SUN, item, name); // cast within a second of forging
        }
        int max = data.getInt(RelicData.S_BS_USES, RelicConfig.blackSunUses());
        int left = Math.max(0, max - data.addUsed(BLACK_SUN));
        data.addHistory(BLACK_SUN, "cast by " + name + " (" + left + " use(s) left)", now);

        if (left > 0) {
            caster.sendSystemMessage(Component.literal("Black Sun: " + left + " use" + (left == 1 ? "" : "s") + " left.")
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
            return;
        }

        // Last use: the staff disappears (one tick later, so the cast finishes cleanly), and the wait begins.
        RelicLimiterMod.defer(() -> RelicLimiterMod.takeFrom(caster, item));
        data.setWaitMs(BLACK_SUN, rollWaitMs());
        data.setHolder(BLACK_SUN, "nobody (used up)");
        data.addHistory(BLACK_SUN, "used up by " + name + ". It can be forged again after a wait", now);
        RelicLimiterMod.broadcast(server, "The Black Sun has been spent! It can be forged again after a while...");
    }

    /** Random real-world wait: usually 10-30 h, sometimes a surprise (1 minute up to ~2 days). */
    static long rollWaitMs() {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double min = RelicConfig.typicalMinHours();
        double max = RelicConfig.typicalMaxHours();
        double shortChance = RelicConfig.shortChance();
        double longChance = RelicConfig.longChance();
        double roll = rnd.nextDouble();
        double hours;
        if (roll < shortChance) {
            double lo = Math.max(RelicConfig.shortestMinutes() / 60.0, 0.0001);
            double hi = Math.max(min, lo * 1.01);
            hours = Math.exp(Math.log(lo) + rnd.nextDouble() * (Math.log(hi) - Math.log(lo))); // log-uniform
        } else if (roll < shortChance + longChance) {
            double hi = Math.max(RelicConfig.longestHours(), max);
            hours = max + rnd.nextDouble() * (hi - max);
        } else {
            hours = min + rnd.nextDouble() * (max - min);
        }
        return Math.max(60_000L, (long) (hours * 3_600_000.0));
    }

    /** Counts the wait down once a second; when it reaches zero the Black Sun recipe is unlocked again. */
    static void tickWaits(MinecraftServer server) {
        RelicData data = RelicData.get(server);
        long now = System.currentTimeMillis();
        long delta = lastTickWallMs == 0 ? 1000 : Math.max(0, Math.min(now - lastTickWallMs, 60_000));
        lastTickWallMs = now;
        data.setLastWallMs(now);

        for (String raw : data.waitIds()) {
            ResourceLocation id = ResourceLocation.tryParse(raw);
            if (id == null) {
                continue;
            }
            long remaining = data.getWaitMs(id) - delta;
            if (remaining > 0) {
                data.setWaitMs(id, remaining);
                continue;
            }
            data.clearWait(id);
            data.release(id);
            data.addHistory(id, "wait is over: it can be forged again", server.overworld().getGameTime());
            RelicLimiterMod.broadcast(server, "The Black Sun can be forged again! The Relic Bench recipe is open.");
            RelicLimiterMod.applyGate(server);
        }
    }

    /** On world start: time the server was OFF counts toward the wait only if that setting is on. */
    static void applyOfflineGap(MinecraftServer server) {
        RelicData data = RelicData.get(server);
        long now = System.currentTimeMillis();
        long last = data.getLastWallMs();
        if (last > 0 && now > last && data.getBool(RelicData.S_BS_OFFLINE, true)) {
            long gap = now - last;
            for (String raw : data.waitIds()) {
                ResourceLocation id = ResourceLocation.tryParse(raw);
                if (id != null) {
                    data.setWaitMs(id, data.getWaitMs(id) - gap);
                }
            }
        }
        lastTickWallMs = now;
        data.setLastWallMs(now);
    }

    static void onStopping(MinecraftServer server) {
        RelicData.get(server).setLastWallMs(System.currentTimeMillis());
        lastTickWallMs = 0;
        counted.clear();
        acceptedByKey.clear();
    }

    // =================================================================== ORBITAL RAILGUN

    @SuppressWarnings("unchecked")
    private static boolean railgunReady() {
        if (railTried) {
            return railReady;
        }
        railTried = true;
        try {
            if (!ModList.get().isLoaded("orbital_railgun")) {
                return false;
            }
            ClassLoader loader = loaderFor("orbital_railgun");
            Class<?> manager = Class.forName(STRIKE_MANAGER, true, loader);
            Class<?> strike = Class.forName(ACTIVE_STRIKE, true, loader);
            Field map = manager.getDeclaredField("ACTIVE_STRIKES");
            map.setAccessible(true);
            strikes = (Map<Object, Object>) map.get(null);
            shooterField = strike.getDeclaredField("shooter");
            shooterField.setAccessible(true);
            keyField = strike.getDeclaredField("key");
            keyField.setAccessible(true);
            railReady = true;
            RelicLimiterMod.LOGGER.info("[Relic Limiter] Connected to the Orbital Railgun strike list.");
        } catch (Throwable t) {
            RelicLimiterMod.LOGGER.error("[Relic Limiter] Could not connect to the Orbital Railgun. Its shot limit is NOT active.", t);
        }
        return railReady;
    }

    static String railgunHookStatus() {
        return railgunReady() ? "connected" : "NOT connected";
    }

    private static ClassLoader loaderFor(String modId) {
        try {
            Optional<?> mod = ModList.get().getModObjectById(modId);
            if (mod.isPresent()) {
                return mod.get().getClass().getClassLoader();
            }
        } catch (Throwable ignored) {
            // fall through
        }
        return Thread.currentThread().getContextClassLoader();
    }

    /** Called every server tick. Cheap: the strike list is empty almost all the time. */
    static void pollRailgun(MinecraftServer server) {
        if (!railgunReady()) {
            return;
        }
        if (strikes.isEmpty()) {
            if (!counted.isEmpty()) {
                counted.clear();
                acceptedByKey.clear();
            }
            return;
        }
        RelicData data = RelicData.get(server);
        boolean enforce = data.isEnabled(RAILGUN) && RelicConfig.restricted().containsKey(RAILGUN);

        counted.keySet().removeIf(s -> !strikes.containsValue(s));
        List<Map.Entry<Object, Object>> snapshot = new ArrayList<>(strikes.entrySet());
        for (Map.Entry<Object, Object> entry : snapshot) {
            Object strike = entry.getValue();
            if (counted.containsKey(strike)) {
                continue;
            }
            counted.put(strike, Boolean.TRUE);
            Object key = entry.getKey();

            ServerPlayer shooter = null;
            try {
                UUID shooterId = (UUID) shooterField.get(strike);
                shooter = shooterId == null ? null : server.getPlayerList().getPlayer(shooterId);
            } catch (Throwable ignored) {
                // unknown shooter: still counted below
            }
            boolean exempt = !enforce || (shooter != null && (shooter.isCreative() || shooter.isSpectator()));
            int max = data.getInt(RelicData.S_RG_SHOTS, RelicConfig.railgunShots());

            if (exempt || data.getUsed(RAILGUN) < max) {
                if (!exempt) {
                    int left = Math.max(0, max - data.addUsed(RAILGUN));
                    String who = shooter == null ? "someone" : shooter.getName().getString();
                    data.addHistory(RAILGUN, "fired by " + who + " (" + left + " shot(s) left)", server.overworld().getGameTime());
                    RelicLimiterMod.broadcast(server, "The Orbital Railgun has fired! "
                            + (left == 0 ? "That was its last shot." : left + " shot(s) remain."));
                }
                acceptedByKey.put(key, strike);
            } else {
                Object previous = acceptedByKey.get(key);
                if (previous != null) {
                    strikes.put(key, previous); // a same-spot second shot replaced the real one: put it back
                } else {
                    strikes.remove(key);
                }
                if (shooter != null) {
                    shooter.sendSystemMessage(Component.literal("The Orbital Railgun has already used its shot(s) in this world.")
                            .withStyle(ChatFormatting.RED));
                }
            }
        }
    }

    // =================================================================== helpers

    /** e.g. "12h 05m" or "3m 20s". */
    static String formatMs(long ms) {
        long totalSeconds = Math.max(0, ms / 1000);
        long h = totalSeconds / 3600;
        long m = (totalSeconds % 3600) / 60;
        long s = totalSeconds % 60;
        if (h > 0) {
            return h + "h " + String.format("%02d", m) + "m";
        }
        return m + "m " + String.format("%02d", s) + "s";
    }
}
