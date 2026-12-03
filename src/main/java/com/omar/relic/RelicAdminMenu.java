package com.omar.relic;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The admin panel: a normal in-game chest screen drawn by the SERVER, so players need no client mod.
 * Nothing in it can be picked up or moved; every click is a button. Open it with /relic menu
 * or by right-clicking the Relic Admin Book (/relic book). Only operators can use it.
 *
 *   Page RELICS : one icon per relic. Click = rule ON/OFF. Shift-click = reset the claim.
 *   Page RULES  : switches (lock, drop on any death, forge sound, Black Sun wait counts offline)
 *                 and +/- buttons for Black Sun uses and Railgun shots.
 *   Page HISTORY: the last 21 changes of hands, newest first.
 */
final class RelicAdminMenu extends ChestMenu {
    enum Page { RELICS, RULES, HISTORY }

    private static final int SIZE = 54;
    private static final int NAV_RELICS = 46;
    private static final int NAV_RULES = 48;
    private static final int NAV_HISTORY = 50;
    private static final int NAV_CLOSE = 52;

    private final SimpleContainer box;
    private final MinecraftServer server;
    private Page page;

    private RelicAdminMenu(int id, Inventory inv, SimpleContainer box, MinecraftServer server, Page page) {
        super(MenuType.GENERIC_9x6, id, inv, box, 6);
        this.box = box;
        this.server = server;
        this.page = page;
    }

    static void open(ServerPlayer player, Page start) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        if (!player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("Only operators can open the Relic admin menu.").withStyle(ChatFormatting.RED));
            return;
        }
        SimpleContainer box = new SimpleContainer(SIZE);
        render(box, server, start);
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new RelicAdminMenu(id, inv, box, server, start),
                Component.literal("Relic Admin")));
    }

    // ------------------------------------------------------------------ menu behaviour

    /** Never calls super: nothing can be picked up, moved, dragged or swapped. */
    @Override
    public void clicked(int slotId, int button, ClickType type, Player player) {
        if (!(player instanceof ServerPlayer sp) || slotId < 0 || slotId >= SIZE) {
            return;
        }
        if (type != ClickType.PICKUP && type != ClickType.QUICK_MOVE) {
            return;
        }
        if (!sp.hasPermissions(2)) {
            sp.closeContainer();
            return;
        }
        handle(slotId, type == ClickType.QUICK_MOVE);
        render(box, server, page);
        broadcastChanges();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return player.hasPermissions(2);
    }

    // ------------------------------------------------------------------ clicks

    private void handle(int slot, boolean shift) {
        RelicData data = RelicData.get(server);
        switch (slot) {
            case NAV_RELICS -> {
                page = Page.RELICS;
                return;
            }
            case NAV_RULES -> {
                page = Page.RULES;
                return;
            }
            case NAV_HISTORY -> {
                page = Page.HISTORY;
                return;
            }
            case NAV_CLOSE -> {
                for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                    if (p.containerMenu == this) {
                        p.closeContainer();
                    }
                }
                return;
            }
            default -> {
            }
        }
        if (page == Page.RELICS) {
            relicClick(data, slot, shift);
        } else if (page == Page.RULES) {
            rulesClick(data, slot);
        }
    }

    private void relicClick(RelicData data, int slot, boolean shift) {
        List<ResourceLocation> ids = new ArrayList<>(RelicConfig.restricted().keySet());
        for (int i = 0; i < ids.size() && i < 4; i++) {
            if (slot != 10 + 2 * i && slot != 19 + 2 * i) {
                continue;
            }
            ResourceLocation id = ids.get(i);
            long now = server.overworld().getGameTime();
            if (shift) {
                if (data.release(id)) {
                    data.addHistory(id, "claim reset by an admin (menu)", now);
                }
            } else {
                data.setEnabled(id, !data.isEnabled(id));
            }
            RelicLimiterMod.applyGate(server);
            RelicLimiterMod.refreshOpenBenches(server);
            return;
        }
    }

    private void rulesClick(RelicData data, int slot) {
        switch (slot) {
            case 10, 19 -> toggle(data, RelicData.S_LOCK, RelicConfig.lockInInventory());
            case 12, 21 -> toggle(data, RelicData.S_DROP_ANY, RelicConfig.dropOnAnyDeath());
            case 14, 23 -> toggle(data, RelicData.S_SOUND, RelicConfig.playSound());
            case 16, 25 -> toggle(data, RelicData.S_BS_OFFLINE, true);
            case 37 -> step(data, RelicData.S_BS_USES, RelicConfig.blackSunUses(), -1);
            case 39 -> step(data, RelicData.S_BS_USES, RelicConfig.blackSunUses(), +1);
            case 41 -> step(data, RelicData.S_RG_SHOTS, RelicConfig.railgunShots(), -1);
            case 43 -> step(data, RelicData.S_RG_SHOTS, RelicConfig.railgunShots(), +1);
            default -> {
            }
        }
    }

    private static void toggle(RelicData data, String key, boolean fallback) {
        data.setBool(key, !data.getBool(key, fallback));
    }

    private static void step(RelicData data, String key, int fallback, int delta) {
        data.setInt(key, Math.max(1, Math.min(64, data.getInt(key, fallback) + delta)));
    }

    // ------------------------------------------------------------------ drawing

    private static void render(Container box, MinecraftServer server, Page page) {
        RelicData data = RelicData.get(server);
        for (int i = 0; i < SIZE; i++) {
            box.setItem(i, label(new ItemStack(Items.GRAY_STAINED_GLASS_PANE), " ", List.of()));
        }
        switch (page) {
            case RELICS -> renderRelics(box, server, data);
            case RULES -> renderRules(box, data);
            case HISTORY -> renderHistory(box, data);
        }
        box.setItem(NAV_RELICS, label(new ItemStack(Items.NETHER_STAR), (page == Page.RELICS ? "> " : "") + "Relics",
                List.of("Switch each relic ON/OFF, reset claims")));
        box.setItem(NAV_RULES, label(new ItemStack(Items.COMPARATOR), (page == Page.RULES ? "> " : "") + "Rules",
                List.of("Locking, death drops, sound, Black Sun and Railgun limits")));
        box.setItem(NAV_HISTORY, label(new ItemStack(Items.BOOK), (page == Page.HISTORY ? "> " : "") + "History",
                List.of("Who forged, took and lost each relic")));
        box.setItem(NAV_CLOSE, label(new ItemStack(Items.BARRIER), "Close", List.of()));
    }

    private static void renderRelics(Container box, MinecraftServer server, RelicData data) {
        List<Map.Entry<ResourceLocation, Item>> relics = new ArrayList<>(RelicConfig.restricted().entrySet());
        for (int i = 0; i < relics.size() && i < 4; i++) {
            ResourceLocation id = relics.get(i).getKey();
            Item item = relics.get(i).getValue();
            boolean on = data.isEnabled(id);
            RelicData.Claim claim = data.getClaim(id);

            List<String> lore = new ArrayList<>();
            lore.add("Rule: " + (on ? "ON (one per world)" : "OFF (works normally)"));
            if (claim == null) {
                lore.add("Not forged yet");
            } else {
                lore.add("First owner: " + claim.who() + " (day " + (claim.gameTime() / 24000L) + ")");
                String holder = data.getHolder(id);
                if (holder != null) {
                    lore.add("Held by: " + holder);
                }
            }
            if (id.equals(UseLimits.BLACK_SUN)) {
                int max = data.getInt(RelicData.S_BS_USES, RelicConfig.blackSunUses());
                lore.add("Casts used: " + data.getUsed(id) + " of " + max);
                long wait = data.getWaitMs(id);
                if (wait >= 0) {
                    lore.add("Can be forged again in: " + UseLimits.formatMs(wait));
                }
            } else if (id.equals(UseLimits.RAILGUN)) {
                int max = data.getInt(RelicData.S_RG_SHOTS, RelicConfig.railgunShots());
                lore.add("Shots used: " + data.getUsed(id) + " of " + max);
            }
            lore.add("");
            lore.add("Click: switch the rule ON/OFF");
            lore.add("Shift-click: reset the claim");

            ItemStack icon = new ItemStack(item);
            box.setItem(10 + 2 * i, label(icon, icon.getHoverName().getString() + (on ? "  [ON]" : "  [OFF]"), lore));
            box.setItem(19 + 2 * i, label(new ItemStack(on ? Items.LIME_CONCRETE : Items.RED_CONCRETE),
                    on ? "Rule ON" : "Rule OFF", List.of("Click to switch")));
        }
    }

    private static void renderRules(Container box, RelicData data) {
        switchPair(box, 10, "Lock relics in the inventory",
                data.getBool(RelicData.S_LOCK, RelicConfig.lockInInventory()), Items.IRON_BARS,
                "ON: God Wand and Black Sun cannot be dropped");
        switchPair(box, 12, "Relic drops on ANY death",
                data.getBool(RelicData.S_DROP_ANY, RelicConfig.dropOnAnyDeath()), Items.SKELETON_SKULL,
                "OFF: only another player's kill moves it (Keep Inventory friendly)");
        switchPair(box, 14, "Sound when a relic is forged",
                data.getBool(RelicData.S_SOUND, RelicConfig.playSound()), Items.NOTE_BLOCK,
                "ON: everyone hears a different sound per weapon");
        switchPair(box, 16, "Black Sun wait counts while server is OFF",
                data.getBool(RelicData.S_BS_OFFLINE, true), Items.CLOCK,
                "OFF: the wait only counts while the server is running");

        int uses = data.getInt(RelicData.S_BS_USES, RelicConfig.blackSunUses());
        box.setItem(37, label(new ItemStack(Items.RED_STAINED_GLASS_PANE), "Black Sun uses: -1", List.of()));
        box.setItem(38, label(new ItemStack(Items.NETHER_STAR, uses), "Black Sun uses: " + uses,
                List.of("Casts before the staff disappears", "(applies to the next forged Black Sun)")));
        box.setItem(39, label(new ItemStack(Items.LIME_STAINED_GLASS_PANE), "Black Sun uses: +1", List.of()));

        int shots = data.getInt(RelicData.S_RG_SHOTS, RelicConfig.railgunShots());
        box.setItem(41, label(new ItemStack(Items.RED_STAINED_GLASS_PANE), "Railgun shots: -1", List.of()));
        box.setItem(42, label(new ItemStack(Items.FIREWORK_ROCKET, shots), "Railgun shots: " + shots,
                List.of("Total shots for the world's Railgun")));
        box.setItem(43, label(new ItemStack(Items.LIME_STAINED_GLASS_PANE), "Railgun shots: +1", List.of()));
    }

    private static void switchPair(Container box, int slot, String name, boolean on, Item icon, String hint) {
        box.setItem(slot, label(new ItemStack(icon), name, List.of(hint, "", "Click to switch")));
        box.setItem(slot + 9, label(new ItemStack(on ? Items.LIME_CONCRETE : Items.RED_CONCRETE),
                on ? "ON" : "OFF", List.of("Click to switch")));
    }

    private static void renderHistory(Container box, RelicData data) {
        List<RelicData.HistoryEntry> all = data.history();
        if (all.isEmpty()) {
            box.setItem(22, label(new ItemStack(Items.PAPER), "No history yet", List.of()));
            return;
        }
        int shown = 0;
        for (int i = all.size() - 1; i >= 0 && shown < 21; i--, shown++) {
            RelicData.HistoryEntry h = all.get(i);
            int slot = 10 + (shown / 7) * 9 + (shown % 7);
            box.setItem(slot, label(new ItemStack(Items.PAPER), "Day " + (h.gameTime() / 24000L) + " - " + h.relic(),
                    List.of(h.text())));
        }
    }

    /** Sets the name and the grey description lines of a button. */
    private static ItemStack label(ItemStack stack, String name, List<String> lore) {
        stack.setHoverName(Component.literal(name).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GOLD)));
        if (!lore.isEmpty()) {
            ListTag list = new ListTag();
            for (String line : lore) {
                list.add(StringTag.valueOf(Component.Serializer.toJson(
                        Component.literal(line).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY)))));
            }
            stack.getOrCreateTagElement("display").put("Lore", list);
        }
        return stack;
    }
}
