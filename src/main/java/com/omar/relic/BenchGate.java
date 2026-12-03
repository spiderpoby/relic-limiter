package com.omar.relic;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The only code that touches ArcaneVortex's Relic Brass Workbench.
 *
 * How the bench works (read from ArcaneVortex 0.7.10): every craft, including shift-click,
 * asks RelicBrassRecipeManager.findMatching(...) which loops over the private map ACTIVE.
 * So when a relic is claimed we take its recipe out of ACTIVE and keep it "parked" here.
 * With the recipe gone, the bench can never show or craft that relic again.
 * When a claim is reset, or the world closes, the recipe is put back exactly as it was.
 *
 * Everything is done with reflection, so this mod does not need the ArcaneVortex jar to build.
 */
final class BenchGate {
    private static final String PKG = "com.luoee.arcanevortex.Content.Block.RelicBrassBlock.";
    private static final String MANAGER_CLASS = PKG + "RelicBrassRecipeManager";
    private static final String RECIPE_CLASS = PKG + "RelicBrassRecipe";
    private static final String MENU_CLASS = PKG + "RelicBrassCraftingMenu";

    private static boolean triedInit;
    private static boolean ready;
    private static Map<String, Object> active;
    private static Method resultMethod;

    /** Recipes we removed from the bench, by recipe id. */
    private static final Map<String, Object> parked = new LinkedHashMap<>();

    private BenchGate() {
    }

    static boolean isBench(AbstractContainerMenu menu) {
        return menu != null && MENU_CLASS.equals(menu.getClass().getName());
    }

    static String hookStatus() {
        return init() ? "connected" : "NOT connected (check the game log for [Relic Limiter])";
    }

    @SuppressWarnings("unchecked")
    private static synchronized boolean init() {
        if (triedInit) {
            return ready;
        }
        triedInit = true;
        try {
            if (!ModList.get().isLoaded("arcanevortex")) {
                RelicLimiterMod.LOGGER.warn("[Relic Limiter] ArcaneVortex is not installed, so there is no Relic Bench to control.");
                return false;
            }
            ClassLoader loader = findLoader();
            Class<?> manager = Class.forName(MANAGER_CLASS, true, loader);
            Class<?> recipe = Class.forName(RECIPE_CLASS, true, loader);
            Field activeField = manager.getDeclaredField("ACTIVE");
            activeField.setAccessible(true);
            active = (Map<String, Object>) activeField.get(null);
            resultMethod = recipe.getMethod("result");
            ready = true;
            RelicLimiterMod.LOGGER.info("[Relic Limiter] Connected to the ArcaneVortex Relic Brass Workbench ({} recipes loaded).", active.size());
        } catch (Throwable t) {
            RelicLimiterMod.LOGGER.error("[Relic Limiter] Could not connect to the Relic Bench. ArcaneVortex may have changed its code.", t);
        }
        return ready;
    }

    private static ClassLoader findLoader() {
        try {
            Optional<?> mod = ModList.get().getModObjectById("arcanevortex");
            if (mod.isPresent()) {
                return mod.get().getClass().getClassLoader();
            }
        } catch (Throwable ignored) {
            // fall through to the default loader
        }
        return Thread.currentThread().getContextClassLoader();
    }

    private static ResourceLocation resultId(Object recipe) {
        try {
            ItemStack stack = (ItemStack) resultMethod.invoke(recipe);
            if (stack == null || stack.isEmpty()) {
                return null;
            }
            return ForgeRegistries.ITEMS.getKey(stack.getItem());
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Makes the bench match the claims: recipes whose result is in {@code blocked} are removed,
     * and anything we removed earlier that is no longer blocked is put back.
     *
     * @return true if anything changed
     */
    static synchronized boolean sync(Set<ResourceLocation> blocked) {
        if (!init()) {
            return false;
        }
        boolean changed = false;

        List<Map.Entry<String, Object>> snapshot = new ArrayList<>();
        for (Map.Entry<String, Object> e : active.entrySet()) {
            snapshot.add(new AbstractMap.SimpleEntry<>(e.getKey(), e.getValue()));
        }
        for (Map.Entry<String, Object> e : snapshot) {
            ResourceLocation id = resultId(e.getValue());
            if (id != null && blocked.contains(id)) {
                parked.put(e.getKey(), e.getValue());
                active.remove(e.getKey());
                changed = true;
            }
        }

        Iterator<Map.Entry<String, Object>> it = parked.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Object> e = it.next();
            ResourceLocation id = resultId(e.getValue());
            if (id == null || !blocked.contains(id)) {
                active.putIfAbsent(e.getKey(), e.getValue());
                it.remove();
                changed = true;
            }
        }
        return changed;
    }

    /** Puts every parked recipe back. Called when a world closes so nothing leaks into the next world. */
    static synchronized void restoreAll() {
        if (!ready) {
            return;
        }
        for (Map.Entry<String, Object> e : parked.entrySet()) {
            active.putIfAbsent(e.getKey(), e.getValue());
        }
        parked.clear();
    }

    /** Makes an open bench re-check its grid so a result that just got blocked disappears right away. */
    static void refresh(AbstractContainerMenu menu) {
        try {
            Method getCraftSlots = menu.getClass().getMethod("getCraftSlots");
            Object container = getCraftSlots.invoke(menu);
            if (container instanceof Container c) {
                menu.slotsChanged(c);
            }
        } catch (Throwable t) {
            RelicLimiterMod.LOGGER.debug("[Relic Limiter] Could not refresh the open bench.", t);
        }
    }
}
