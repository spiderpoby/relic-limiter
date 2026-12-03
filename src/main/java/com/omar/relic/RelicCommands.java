package com.omar.relic;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 *  /relic status                       - anyone: each relic's switch, first owner and current holder
 *  /relic history                      - anyone: the last 10 changes of hands
 *  /relic on <item|all>                - op: turn the one-owner rule ON (default)
 *  /relic off <item|all>               - op: turn it OFF (recipe works normally, nothing is claimed)
 *  /relic reset <item|all>             - op: release a claim so it can be forged again
 *  /relic restore <item> <player>      - op: give a lost relic back WITHOUT wiping its claim
 *  /relic menu                         - op: open the admin panel
 *  /relic book                         - op: get the Relic Admin Book (right-click it to open the panel)
 */
final class RelicCommands {
    private RelicCommands() {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("relic")
                .then(Commands.literal("status")
                        .executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("history")
                        .executes(ctx -> history(ctx.getSource())))
                .then(Commands.literal("menu")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            RelicAdminMenu.open(ctx.getSource().getPlayerOrException(), RelicAdminMenu.Page.RELICS);
                            return 1;
                        }))
                .then(Commands.literal("book")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> giveBook(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("on")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("all")
                                .executes(ctx -> toggle(ctx.getSource(), null, true)))
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(RelicConfig.restricted().keySet(), builder))
                                .executes(ctx -> toggle(ctx.getSource(), ResourceLocationArgument.getId(ctx, "item"), true))))
                .then(Commands.literal("off")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("all")
                                .executes(ctx -> toggle(ctx.getSource(), null, false)))
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(RelicConfig.restricted().keySet(), builder))
                                .executes(ctx -> toggle(ctx.getSource(), ResourceLocationArgument.getId(ctx, "item"), false))))
                .then(Commands.literal("reset")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("all")
                                .executes(ctx -> reset(ctx.getSource(), null)))
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(RelicConfig.restricted().keySet(), builder))
                                .executes(ctx -> reset(ctx.getSource(), ResourceLocationArgument.getId(ctx, "item")))))
                .then(Commands.literal("restore")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(RelicConfig.restricted().keySet(), builder))
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ctx -> restore(ctx.getSource(),
                                                ResourceLocationArgument.getId(ctx, "item"),
                                                EntityArgument.getPlayer(ctx, "player")))))));
    }

    private static int status(CommandSourceStack src) {
        MinecraftServer server = src.getServer();
        RelicData data = RelicData.get(server);
        final Component header = Component.literal("Relic Limiter - Relic Bench: " + BenchGate.hookStatus()
                + " | Railgun: " + UseLimits.railgunHookStatus());
        src.sendSuccess(() -> header, false);
        for (ResourceLocation id : RelicConfig.restricted().keySet()) {
            RelicData.Claim claim = data.getClaim(id);
            String state = data.isEnabled(id) ? "ON" : "OFF";
            String text;
            if (claim == null) {
                text = " - " + id + " [" + state + "]: not forged yet";
            } else {
                String holder = data.getHolder(id);
                text = " - " + id + " [" + state + "]: first owner " + claim.who()
                        + " (day " + (claim.gameTime() / 24000L) + ")"
                        + (holder == null ? "" : ", held by " + holder);
            }
            if (id.equals(UseLimits.BLACK_SUN)) {
                int max = data.getInt(RelicData.S_BS_USES, RelicConfig.blackSunUses());
                text += " | casts " + data.getUsed(id) + "/" + max;
                long wait = data.getWaitMs(id);
                if (wait >= 0) {
                    text += " | can be forged again in " + UseLimits.formatMs(wait);
                }
            } else if (id.equals(UseLimits.RAILGUN)) {
                int max = data.getInt(RelicData.S_RG_SHOTS, RelicConfig.railgunShots());
                text += " | shots " + data.getUsed(id) + "/" + max;
            }
            final Component line = Component.literal(text);
            src.sendSuccess(() -> line, false);
        }
        return 1;
    }

    private static int giveBook(ServerPlayer player) {
        ItemStack book = new ItemStack(Items.BOOK);
        book.setHoverName(Component.literal("Relic Admin Book").withStyle(ChatFormatting.GOLD));
        book.getOrCreateTag().putBoolean(RelicLimiterMod.ADMIN_BOOK_TAG, true);
        if (!player.getInventory().add(book)) {
            player.drop(book, false);
        }
        player.sendSystemMessage(Component.literal("Right-click the book to open the Relic admin panel.").withStyle(ChatFormatting.YELLOW));
        return 1;
    }

    private static int history(CommandSourceStack src) {
        List<RelicData.HistoryEntry> all = RelicData.get(src.getServer()).history();
        if (all.isEmpty()) {
            src.sendSuccess(() -> Component.literal("No relic history yet."), false);
            return 0;
        }
        int from = Math.max(0, all.size() - 10);
        for (int i = from; i < all.size(); i++) {
            RelicData.HistoryEntry h = all.get(i);
            final Component line = Component.literal("day " + (h.gameTime() / 24000L) + " - " + h.relic() + ": " + h.text());
            src.sendSuccess(() -> line, false);
        }
        return all.size() - from;
    }

    private static int toggle(CommandSourceStack src, ResourceLocation id, boolean enabled) {
        MinecraftServer server = src.getServer();
        RelicData data = RelicData.get(server);
        int changed = 0;
        for (ResourceLocation relic : RelicConfig.restricted().keySet()) {
            if (id == null || id.equals(relic)) {
                data.setEnabled(relic, enabled);
                changed++;
            }
        }
        RelicLimiterMod.applyGate(server);
        RelicLimiterMod.refreshOpenBenches(server);
        final Component msg = Component.literal("One-owner rule is now " + (enabled ? "ON" : "OFF") + " for " + changed + " relic(s)."
                + (enabled ? "" : " Their recipes work normally and nothing gets claimed while it is off."));
        src.sendSuccess(() -> msg, true);
        return changed;
    }

    private static int reset(CommandSourceStack src, ResourceLocation id) {
        MinecraftServer server = src.getServer();
        RelicData data = RelicData.get(server);
        long now = server.overworld().getGameTime();
        int released = 0;
        for (ResourceLocation relic : RelicConfig.restricted().keySet()) {
            if ((id == null || id.equals(relic)) && data.release(relic)) {
                data.addHistory(relic, "claim reset by an admin", now);
                released++;
            }
        }
        RelicLimiterMod.applyGate(server);
        RelicLimiterMod.refreshOpenBenches(server);
        final Component msg = Component.literal("Released " + released + " relic claim(s). Their recipes work again. "
                + "(If the relic still exists in someone's inventory, it will be claimed again within a second.)");
        src.sendSuccess(() -> msg, true);
        return released;
    }

    /** Gives a relic back (e.g. lost in lava) without touching who the first owner was. */
    private static int restore(CommandSourceStack src, ResourceLocation id, ServerPlayer target) throws CommandSyntaxException {
        Item item = RelicConfig.restricted().get(id);
        if (item == null) {
            src.sendFailure(Component.literal("Unknown relic: " + id));
            return 0;
        }
        MinecraftServer server = src.getServer();
        RelicData data = RelicData.get(server);
        long now = server.overworld().getGameTime();
        String name = target.getName().getString();

        boolean delivered = target.getInventory().getFreeSlot() >= 0 && target.getInventory().add(new ItemStack(item));
        if (!delivered) {
            data.queuePending(target.getUUID(), id);
        }
        data.setHolder(id, name);
        data.addHistory(id, "restored by an admin to " + name, now);

        final Component msg = Component.literal(delivered
                ? "Gave " + id + " to " + name + ". Its claim was not changed."
                : name + "'s inventory is full, so it will arrive when they have a free slot.");
        src.sendSuccess(() -> msg, true);
        return 1;
    }
}
