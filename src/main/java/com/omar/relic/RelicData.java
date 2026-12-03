package com.omar.relic;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything the mod remembers about one world, saved in the world folder
 * (data/relic_limiter.dat), so every world has its own separate record:
 * claims, current holders, history, relics waiting for a free slot, the ON/OFF switch per relic,
 * how many uses each relic has used, Black Sun wait timers, and the admin's per-world settings.
 */
public class RelicData extends SavedData {
    private static final String NAME = "relic_limiter";
    private static final int MAX_HISTORY = 300;

    // setting keys (the admin menu edits these; the config file only provides the defaults)
    public static final String S_LOCK = "lock_in_inventory";
    public static final String S_DROP_ANY = "drop_on_any_death";
    public static final String S_SOUND = "forge_sound";
    public static final String S_BS_OFFLINE = "black_sun_wait_counts_offline";
    public static final String S_BS_USES = "black_sun_uses";
    public static final String S_RG_SHOTS = "railgun_shots";

    public record Claim(String who, long gameTime) {
    }

    public record HistoryEntry(String relic, String text, long gameTime) {
    }

    private final Map<String, Claim> claims = new LinkedHashMap<>();
    private final Map<String, String> holders = new LinkedHashMap<>();
    private final List<HistoryEntry> history = new ArrayList<>();
    private final Map<String, List<String>> pending = new LinkedHashMap<>();
    private final Set<String> switchedOff = new HashSet<>();
    private final Map<String, Integer> used = new LinkedHashMap<>();
    private final Map<String, Long> waits = new LinkedHashMap<>();
    private final Map<String, Boolean> boolSettings = new LinkedHashMap<>();
    private final Map<String, Integer> intSettings = new LinkedHashMap<>();
    private long lastWallMs = 0L;

    public static RelicData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(RelicData::load, RelicData::new, NAME);
    }

    private static RelicData load(CompoundTag tag) {
        RelicData data = new RelicData();

        CompoundTag all = tag.getCompound("claims");
        for (String key : all.getAllKeys()) {
            CompoundTag c = all.getCompound(key);
            data.claims.put(key, new Claim(c.getString("who"), c.getLong("time")));
        }
        data.switchedOff.addAll(tag.getCompound("switched_off").getAllKeys());

        CompoundTag held = tag.getCompound("holders");
        for (String key : held.getAllKeys()) {
            data.holders.put(key, held.getString(key));
        }

        ListTag hist = tag.getList("history", 10);
        for (int i = 0; i < hist.size(); i++) {
            CompoundTag c = hist.getCompound(i);
            data.history.add(new HistoryEntry(c.getString("relic"), c.getString("text"), c.getLong("time")));
        }

        CompoundTag pend = tag.getCompound("pending");
        for (String key : pend.getAllKeys()) {
            ListTag list = pend.getList(key, 8);
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                ids.add(list.getString(i));
            }
            data.pending.put(key, ids);
        }

        CompoundTag usedTag = tag.getCompound("used");
        for (String key : usedTag.getAllKeys()) {
            data.used.put(key, usedTag.getInt(key));
        }
        CompoundTag waitTag = tag.getCompound("waits");
        for (String key : waitTag.getAllKeys()) {
            data.waits.put(key, waitTag.getLong(key));
        }
        CompoundTag bools = tag.getCompound("bool_settings");
        for (String key : bools.getAllKeys()) {
            data.boolSettings.put(key, bools.getBoolean(key));
        }
        CompoundTag ints = tag.getCompound("int_settings");
        for (String key : ints.getAllKeys()) {
            data.intSettings.put(key, ints.getInt(key));
        }
        data.lastWallMs = tag.getLong("last_wall_ms");
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        CompoundTag all = new CompoundTag();
        for (Map.Entry<String, Claim> e : claims.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("who", e.getValue().who());
            c.putLong("time", e.getValue().gameTime());
            all.put(e.getKey(), c);
        }
        tag.put("claims", all);

        CompoundTag off = new CompoundTag();
        for (String id : switchedOff) {
            off.putBoolean(id, true);
        }
        tag.put("switched_off", off);

        CompoundTag held = new CompoundTag();
        for (Map.Entry<String, String> e : holders.entrySet()) {
            held.putString(e.getKey(), e.getValue());
        }
        tag.put("holders", held);

        ListTag hist = new ListTag();
        for (HistoryEntry h : history) {
            CompoundTag c = new CompoundTag();
            c.putString("relic", h.relic());
            c.putString("text", h.text());
            c.putLong("time", h.gameTime());
            hist.add(c);
        }
        tag.put("history", hist);

        CompoundTag pend = new CompoundTag();
        for (Map.Entry<String, List<String>> e : pending.entrySet()) {
            ListTag list = new ListTag();
            for (String id : e.getValue()) {
                list.add(StringTag.valueOf(id));
            }
            pend.put(e.getKey(), list);
        }
        tag.put("pending", pend);

        CompoundTag usedTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : used.entrySet()) {
            usedTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("used", usedTag);

        CompoundTag waitTag = new CompoundTag();
        for (Map.Entry<String, Long> e : waits.entrySet()) {
            waitTag.putLong(e.getKey(), e.getValue());
        }
        tag.put("waits", waitTag);

        CompoundTag bools = new CompoundTag();
        for (Map.Entry<String, Boolean> e : boolSettings.entrySet()) {
            bools.putBoolean(e.getKey(), e.getValue());
        }
        tag.put("bool_settings", bools);

        CompoundTag ints = new CompoundTag();
        for (Map.Entry<String, Integer> e : intSettings.entrySet()) {
            ints.putInt(e.getKey(), e.getValue());
        }
        tag.put("int_settings", ints);

        tag.putLong("last_wall_ms", lastWallMs);
        return tag;
    }

    // ---------------------------------------------------------------- on / off

    /** True unless an admin switched this relic's rule OFF in this world. */
    public boolean isEnabled(ResourceLocation id) {
        return !switchedOff.contains(id.toString());
    }

    public void setEnabled(ResourceLocation id, boolean enabled) {
        boolean changed = enabled ? switchedOff.remove(id.toString()) : switchedOff.add(id.toString());
        if (changed) {
            setDirty();
        }
    }

    // ---------------------------------------------------------------- claims

    public boolean isClaimed(ResourceLocation id) {
        return claims.containsKey(id.toString());
    }

    public Claim getClaim(ResourceLocation id) {
        return claims.get(id.toString());
    }

    public void claim(ResourceLocation id, String who, long gameTime) {
        claims.put(id.toString(), new Claim(who == null ? "unknown" : who, gameTime));
        setDirty();
    }

    /** Releases the claim and clears that relic's use counter and wait timer. */
    public boolean release(ResourceLocation id) {
        String key = id.toString();
        boolean removed = claims.remove(key) != null;
        holders.remove(key);
        used.remove(key);
        waits.remove(key);
        if (removed) {
            setDirty();
        }
        return removed;
    }

    public int releaseAll() {
        int n = claims.size();
        if (n > 0 || !used.isEmpty() || !waits.isEmpty()) {
            claims.clear();
            holders.clear();
            used.clear();
            waits.clear();
            setDirty();
        }
        return n;
    }

    // ---------------------------------------------------------------- holder + history

    public String getHolder(ResourceLocation id) {
        return holders.get(id.toString());
    }

    public void setHolder(ResourceLocation id, String name) {
        holders.put(id.toString(), name);
        setDirty();
    }

    public void addHistory(ResourceLocation id, String text, long gameTime) {
        history.add(new HistoryEntry(id.toString(), text, gameTime));
        while (history.size() > MAX_HISTORY) {
            history.remove(0);
        }
        setDirty();
    }

    public List<HistoryEntry> history() {
        return Collections.unmodifiableList(history);
    }

    // ---------------------------------------------------------------- relics waiting for a free slot

    public void queuePending(UUID player, ResourceLocation id) {
        pending.computeIfAbsent(player.toString(), k -> new ArrayList<>()).add(id.toString());
        setDirty();
    }

    /** A copy, so it is safe to call removePending while looping over it. */
    public List<String> pendingFor(UUID player) {
        List<String> list = pending.get(player.toString());
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    public void removePending(UUID player, String id) {
        List<String> list = pending.get(player.toString());
        if (list != null && list.remove(id)) {
            if (list.isEmpty()) {
                pending.remove(player.toString());
            }
            setDirty();
        }
    }

    // ---------------------------------------------------------------- uses (Black Sun casts, Railgun shots)

    public int getUsed(ResourceLocation id) {
        return used.getOrDefault(id.toString(), 0);
    }

    /** @return the new total */
    public int addUsed(ResourceLocation id) {
        int now = getUsed(id) + 1;
        used.put(id.toString(), now);
        setDirty();
        return now;
    }

    // ---------------------------------------------------------------- Black Sun wait timer (real-world milliseconds)

    /** Remaining wait in ms, or -1 when there is no timer running. */
    public long getWaitMs(ResourceLocation id) {
        return waits.getOrDefault(id.toString(), -1L);
    }

    public void setWaitMs(ResourceLocation id, long ms) {
        waits.put(id.toString(), ms);
        setDirty();
    }

    public void clearWait(ResourceLocation id) {
        if (waits.remove(id.toString()) != null) {
            setDirty();
        }
    }

    public List<String> waitIds() {
        return new ArrayList<>(waits.keySet());
    }

    public long getLastWallMs() {
        return lastWallMs;
    }

    public void setLastWallMs(long ms) {
        lastWallMs = ms;
        setDirty();
    }

    // ---------------------------------------------------------------- per-world settings

    public boolean getBool(String key, boolean fallback) {
        return boolSettings.getOrDefault(key, fallback);
    }

    public void setBool(String key, boolean value) {
        boolSettings.put(key, value);
        setDirty();
    }

    public int getInt(String key, int fallback) {
        return intSettings.getOrDefault(key, fallback);
    }

    public void setInt(String key, int value) {
        intSettings.put(key, value);
        setDirty();
    }
}
