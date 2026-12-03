package com.omar.relic;

import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Relic Limiter: chosen items can only exist once per world.
 *
 *  - The first survival player to hold a relic is its first owner; its Relic Bench recipe is then switched off.
 *  - Locked relics cannot be dropped or tossed.
 *  - A relic only changes hands when another player kills its holder (or an admin restores it).
 *  - If the killer's inventory is full, the relic waits and arrives when they have a free slot.
 *  - Every change of hands is written to a history, and everyone hears when a relic is first forged.
 */
@Mod(RelicLimiterMod.MODID)
public class RelicLimiterMod {
    public static final String MODID = "relic_limiter";
    public static final Logger LOGGER = LogUtils.getLogger();

    /** NBT flag that marks the Relic Admin Book (a renamed vanilla book). */
    public static final String ADMIN_BOOK_TAG = "RelicAdminBook";

    private static MinecraftServer currentServer;
    private static final List<Runnable> DEFERRED = new ArrayList<>();

    public RelicLimiterMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, RelicConfig.SPEC);
        MinecraftForge.EVENT_BUS.register(this);
    }

    // ------------------------------------------------------------------ world lifecycle

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        currentServer = event.getServer();
        RelicConfig.warnAboutUnknownItems();
        BenchGate.restoreAll();
        UseLimits.applyOfflineGap(currentServer);
        applyGate(currentServer);
        LOGGER.info("[Relic Limiter] Watching {} relic(s) in this world.", RelicConfig.restricted().size());
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        // Put every recipe back so the next world you open starts clean.
        UseLimits.onStopping(event.getServer());
        BenchGate.restoreAll();
        DEFERRED.clear();
        currentServer = null;
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        RelicCommands.register(event.getDispatcher());
    }

    // ------------------------------------------------------------------ keeping the bench in sync

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || currentServer == null) {
            return;
        }
        if (!DEFERRED.isEmpty()) {
            List<Runnable> todo = new ArrayList<>(DEFERRED);
            DEFERRED.clear();
            todo.forEach(Runnable::run);
        }
        // Every tick: catch an extra Railgun shot before it can do anything (it waits 20 s before it acts).
        UseLimits.pollRailgun(currentServer);
        // Once a second: Black Sun wait timer, and re-apply the bench in case ArcaneVortex reloaded (/reload).
        if (currentServer.getTickCount() % 20 == 0) {
            UseLimits.tickWaits(currentServer);
            applyGate(currentServer);
        }
    }

    /** Runs something one tick later (e.g. removing the Black Sun after its last cast has finished). */
    static void defer(Runnable task) {
        DEFERRED.add(task);
    }

    // ------------------------------------------------------------------ per-world settings (admin menu), config = defaults

    static boolean lockOn(RelicData data) {
        return data.getBool(RelicData.S_LOCK, RelicConfig.lockInInventory());
    }

    static boolean dropOnAnyDeath(RelicData data) {
        return data.getBool(RelicData.S_DROP_ANY, RelicConfig.dropOnAnyDeath());
    }

    static boolean soundOn(RelicData data) {
        return data.getBool(RelicData.S_SOUND, RelicConfig.playSound());
    }

    /** Makes the Relic Bench match the saved claims of this world. */
    static void applyGate(MinecraftServer server) {
        RelicData data = RelicData.get(server);
        Set<ResourceLocation> blocked = new HashSet<>();
        for (ResourceLocation id : RelicConfig.restricted().keySet()) {
            if (data.isEnabled(id) && data.isClaimed(id)) {
                blocked.add(id);
            }
        }
        if (BenchGate.sync(blocked)) {
            refreshOpenBenches(server);
        }
    }

    static void refreshOpenBenches(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (BenchGate.isBench(p.containerMenu)) {
                BenchGate.refresh(p.containerMenu);
            }
        }
    }

    // ------------------------------------------------------------------ noticing a relic

    @SubscribeEvent
    public void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side != LogicalSide.SERVER) {
            return;
        }
        if (!(event.player instanceof ServerPlayer player)) {
            return;
        }
        // Every tick while the bench is open (so a fresh craft is noticed instantly),
        // otherwise once a second.
        boolean benchOpen = BenchGate.isBench(player.containerMenu);
        boolean everySecond = player.tickCount % 20 == 0;
        if (!benchOpen && !everySecond) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        RelicData data = RelicData.get(server);

        if (everySecond) {
            deliverPending(player, data);
        }

        // Creative and spectator players never claim a relic (admin testing).
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        long now = server.overworld().getGameTime();
        String name = player.getName().getString();
        for (Map.Entry<ResourceLocation, Item> entry : RelicConfig.restricted().entrySet()) {
            ResourceLocation id = entry.getKey();
            Item item = entry.getValue();
            if (!data.isEnabled(id) || !holds(player, item)) {
                continue;
            }
            if (!data.isClaimed(id)) {
                keepOnlyOne(player, item); // e.g. a shift-click that crafted several at once
                claim(server, data, id, item, name);
            } else if (!name.equals(data.getHolder(id))) {
                data.setHolder(id, name);
                data.addHistory(id, "now held by " + name, now);
            }
        }
    }

    /** Covers a craft whose result was dropped on the ground because the inventory was full. */
    @SubscribeEvent
    public void onItemEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof ItemEntity itemEntity)) {
            return;
        }
        MinecraftServer server = event.getLevel().getServer();
        if (server == null) {
            return;
        }
        ItemStack stack = itemEntity.getItem();
        if (stack.isEmpty()) {
            return;
        }
        RelicData data = RelicData.get(server);
        for (Map.Entry<ResourceLocation, Item> entry : RelicConfig.restricted().entrySet()) {
            if (data.isEnabled(entry.getKey()) && stack.is(entry.getValue()) && !data.isClaimed(entry.getKey())) {
                claim(server, data, entry.getKey(), entry.getValue(), null);
            }
        }
    }

    @SubscribeEvent
    public void onEntityJoin(EntityJoinLevelEvent event) {
        UseLimits.onBlackSunCast(event);
    }

    // ------------------------------------------------------------------ the Relic Admin Book

    @SubscribeEvent
    public void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (!stack.is(Items.BOOK) || stack.getTag() == null || !stack.getTag().getBoolean(ADMIN_BOOK_TAG)) {
            return;
        }
        event.setCanceled(true);
        RelicAdminMenu.open(player, RelicAdminMenu.Page.RELICS);
    }

    // ------------------------------------------------------------------ locked in the inventory

    @SubscribeEvent
    public void onItemToss(ItemTossEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player) || player.isCreative()) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        ItemStack stack = event.getEntity().getItem();
        RelicData data = RelicData.get(server);
        if (!lockOn(data)) {
            return;
        }
        for (Map.Entry<ResourceLocation, Item> entry : RelicConfig.restricted().entrySet()) {
            ResourceLocation id = entry.getKey();
            if (RelicConfig.isLocked(id) && data.isEnabled(id) && stack.is(entry.getValue())) {
                event.setCanceled(true); // Forge gives the item back to the player
                player.sendSystemMessage(Component.literal("The " + stack.getHoverName().getString()
                        + " is bound to you and can't be dropped.").withStyle(ChatFormatting.RED));
                return;
            }
        }
    }

    // ------------------------------------------------------------------ changing hands

    /**
     * Keep Inventory means a relic normally stays with its holder. It only moves when another
     * player lands the killing blow (or on every death, if drop_on_any_death is on).
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)) {
            return;
        }
        MinecraftServer server = victim.getServer();
        if (server == null) {
            return;
        }
        ServerPlayer killer = null;
        if (event.getSource().getEntity() instanceof ServerPlayer k && k != victim) {
            killer = k;
        }
        RelicData data = RelicData.get(server);
        if (killer == null && !dropOnAnyDeath(data)) {
            return; // mob, lava, fall...: the holder keeps it
        }
        long now = server.overworld().getGameTime();
        String victimName = victim.getName().getString();

        for (Map.Entry<ResourceLocation, Item> entry : RelicConfig.restricted().entrySet()) {
            ResourceLocation id = entry.getKey();
            if (!data.isEnabled(id) || !data.isClaimed(id)) {
                continue;
            }
            ItemStack taken = takeFrom(victim, entry.getValue());
            if (taken.isEmpty()) {
                continue;
            }
            taken.setCount(1);
            String relicName = taken.getHoverName().getString();
            if (killer != null) {
                handOver(server, data, killer, victimName, id, taken, relicName, now);
            } else {
                ItemEntity drop = new ItemEntity(victim.level(), victim.getX(), victim.getY(), victim.getZ(), taken);
                drop.setDefaultPickUpDelay();
                victim.level().addFreshEntity(drop);
                data.setHolder(id, "on the ground");
                data.addHistory(id, "dropped when " + victimName + " died", now);
                broadcast(server, victimName + " died and dropped the " + relicName + "!");
            }
        }
    }

    private static void handOver(MinecraftServer server, RelicData data, ServerPlayer killer, String victimName,
                                 ResourceLocation id, ItemStack stack, String relicName, long now) {
        String killerName = killer.getName().getString();
        data.setHolder(id, killerName);
        data.addHistory(id, "taken by " + killerName + " from " + victimName, now);

        boolean delivered = killer.getInventory().getFreeSlot() >= 0 && killer.getInventory().add(stack);
        if (delivered) {
            broadcast(server, killerName + " took the " + relicName + " from " + victimName + "!");
        } else {
            // Inventory full: the relic waits for them and arrives as soon as there is a free slot.
            data.queuePending(killer.getUUID(), id);
            broadcast(server, killerName + " won the " + relicName + " from " + victimName
                    + "! It arrives when they have a free inventory slot.");
            killer.sendSystemMessage(Component.literal("Your inventory is full! The " + relicName
                    + " will arrive as soon as you free up a slot.").withStyle(ChatFormatting.RED));
        }
    }

    private static void deliverPending(ServerPlayer player, RelicData data) {
        List<String> waiting = data.pendingFor(player.getUUID());
        if (waiting.isEmpty()) {
            return;
        }
        Map<ResourceLocation, Item> relics = RelicConfig.restricted();
        for (String raw : waiting) {
            ResourceLocation id = ResourceLocation.tryParse(raw);
            Item item = id == null ? null : relics.get(id);
            if (item == null) {
                data.removePending(player.getUUID(), raw);
                continue;
            }
            if (player.getInventory().getFreeSlot() < 0) {
                return; // still full, try again next second
            }
            ItemStack stack = new ItemStack(item);
            if (player.getInventory().add(stack)) {
                data.removePending(player.getUUID(), raw);
                player.sendSystemMessage(Component.literal("Your " + stack.getHoverName().getString()
                        + " has arrived!").withStyle(ChatFormatting.GOLD));
            }
        }
    }

    static ItemStack takeFrom(ServerPlayer player, Item item) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(item)) {
                ItemStack copy = s.copy();
                inv.setItem(i, ItemStack.EMPTY);
                return copy;
            }
        }
        ItemStack carried = player.containerMenu.getCarried();
        if (carried.is(item)) {
            ItemStack copy = carried.copy();
            player.containerMenu.setCarried(ItemStack.EMPTY);
            return copy;
        }
        return ItemStack.EMPTY;
    }

    // ------------------------------------------------------------------ helpers

    private static boolean holds(ServerPlayer player, Item item) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(item)) {
                return true;
            }
        }
        return player.containerMenu.getCarried().is(item);
    }

    private static void keepOnlyOne(ServerPlayer player, Item item) {
        boolean kept = false;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.is(item)) {
                continue;
            }
            if (!kept) {
                kept = true;
                if (s.getCount() > 1) {
                    s.setCount(1);
                }
            } else {
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        ItemStack carried = player.containerMenu.getCarried();
        if (carried.is(item)) {
            if (kept) {
                player.containerMenu.setCarried(ItemStack.EMPTY);
            } else if (carried.getCount() > 1) {
                carried.setCount(1);
            }
        }
    }

    static void broadcast(MinecraftServer server, String text) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(text).withStyle(ChatFormatting.YELLOW), false);
    }

    static void claim(MinecraftServer server, RelicData data, ResourceLocation id, Item item, String who) {
        long now = server.overworld().getGameTime();
        data.claim(id, who, now);
        data.setHolder(id, who == null ? "on the ground" : who);
        data.addHistory(id, "forged by " + (who == null ? "someone (dropped item)" : who), now);
        LOGGER.info("[Relic Limiter] {} claimed by {}", id, who == null ? "a dropped item" : who);

        Component name = new ItemStack(item).getHoverName();
        MutableComponent msg = Component.literal(who == null ? "" : who + " has claimed ").withStyle(ChatFormatting.YELLOW);
        msg.append(name.copy().withStyle(ChatFormatting.GOLD));
        msg.append(Component.literal(who == null ? " now exists! " : "! ").withStyle(ChatFormatting.YELLOW));
        msg.append(Component.literal("It can no longer be forged in this world.").withStyle(ChatFormatting.YELLOW));
        server.getPlayerList().broadcastSystemMessage(msg, false);
        playForgeSound(server, data, id);

        applyGate(server);
        refreshOpenBenches(server);
    }

    /** A different sound per weapon, so players know which one just appeared. */
    private static void playForgeSound(MinecraftServer server, RelicData data, ResourceLocation id) {
        if (!soundOn(data)) {
            return;
        }
        SoundEvent sound = switch (id.getPath()) {
            case "god_wand" -> SoundEvents.ENDER_DRAGON_GROWL;
            case "staff" -> SoundEvents.WITHER_SPAWN;
            case "orbital_railgun" -> SoundEvents.LIGHTNING_BOLT_THUNDER;
            default -> SoundEvents.UI_TOAST_CHALLENGE_COMPLETE;
        };
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.playNotifySound(sound, SoundSource.MASTER, 1.0F, 1.0F);
        }
    }
}
