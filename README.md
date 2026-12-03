# Relic Limiter (Forge 1.20.1) - version 1.3.0

Makes the **God Wand**, **Black Sun Staff** and **Orbital Railgun** one-per-world, forged only at the
ArcaneVortex **Relic Brass Workbench** with the recipes you already made there.

> **Status: written but NOT yet compiled or tested.** It was written by reading the ArcaneVortex 0.7.10, God Wand 1.8.2,
> Black Sun 1.1.1 and Orbital Railgun 1.4.2 jars, but it has never been built or run. Expect to fix a small thing or two on the first build.
> Players do **not** need this mod on their own computers (the admin panel is drawn by the server).

## The rules
1. **One per world.** The first survival player to hold a relic is its **first owner**. Everyone hears an announcement
   (a different sound per weapon) and that relic's recipe is removed from the bench for the rest of that world.
2. **Locked in the inventory.** God Wand and Black Sun cannot be dropped or tossed (survival players).
3. **Changing hands.** With Keep Inventory on, a relic stays with its holder when a mob, lava or a fall kills them.
   It only moves when **another player** lands the killing blow. Turn on "drop on ANY death" (admin panel or config) for plain survival.
4. **Full inventory.** If the killer has no free slot, the relic waits and arrives the moment a slot frees up (survives log-off).
5. **Black Sun: 2 uses, then it disappears.** Each cast is counted (the number of uses is a setting). After the last cast the staff vanishes
   from the caster's inventory and a **random real-world wait** starts: usually 10-30 hours, sometimes a surprise (down to ~1 minute, up to ~2 days).
   When it ends the recipe opens again. The countdown shows in `/relic status` and the admin panel.
   A setting chooses whether the wait also counts while the server is **off**.
6. **Orbital Railgun: one shot total** for the world (the number of shots is a setting). Any extra shot, from the item or from
   `/orbitalstrike`, is cancelled before it does anything.
7. **History.** Every forge, kill, drop, cast, shot and restore is saved (`/relic history`, or the History page).
8. **Per world.** Everything is saved in each world's folder. Closing a world puts every recipe back.
9. **On/off switch** per relic. OFF means normal recipes and no limits (good for testing). Creative/spectator players are never limited.

## Admin panel (the "book")
`/relic book` gives you a **Relic Admin Book**. Right-click it (or run `/relic menu`) to open a chest-style panel with three pages:
- **Relics:** each weapon with its owner, holder, uses and countdown. Click = rule ON/OFF. Shift-click = reset the claim.
- **Rules:** switches for locking, drop-on-any-death, forge sound, Black Sun wait counting offline, plus +/- for Black Sun uses and Railgun shots.
- **History:** the last 21 changes of hands.
Nothing in the panel can be picked up. Only operators can open or use it.

## Commands
| Command | Who | What |
|---|---|---|
| `/relic status` | anyone | switch, first owner, holder, uses, countdown, and whether the hooks are connected |
| `/relic history` | anyone | the last 10 changes of hands |
| `/relic menu`, `/relic book` | op | open the admin panel / get the admin book |
| `/relic on\|off <item or all>` | op | rule ON/OFF |
| `/relic reset <item or all>` | op | release a claim (and its uses/wait); destroy the old copy first, or it re-claims |
| `/relic restore <item> <player>` | op | give a lost relic back **without** changing the first owner |

## Config (config/relic_limiter-common.toml, created on first launch)
Everything is pre-filled; the admin panel overrides these per world. Includes the Black Sun wait odds
(`black_sun_typical_wait_min_hours` / `_max_hours`, `black_sun_short_wait_chance`, `black_sun_long_wait_chance`, ...).

## Install
Build the jar (below), put `relic_limiter-1.3.0.jar` in your Home profile's `mods` folder (or the server's).
The datapack `GodWand_NoVanillaRecipe.zip` still works with God Wand 1.8.2.

## Quick test (throwaway world; use `/relic off all` first if you want to `/give` things)
1. `/relic status`: Relic Bench and Railgun should both say **connected**.
2. Forge the God Wand: chat announces it and the sound plays. The same ingredients no longer give a second one.
3. Try to drop it (refused). Have another player kill the holder: it moves to the killer. Fill the killer's inventory first: it waits, then arrives.
4. Black Sun: cast it twice. After the second cast the staff disappears and `/relic status` shows a countdown.
   (Tip: temporarily set the wait settings very low in the config to test the unlock.)
5. Railgun: fire once (works), fire again (cancelled, red message). `/relic status` shows shots 1/1.
6. `/relic book`, right-click it, click through the three pages and flip a switch.
7. Open a *different* world: everything is fresh (per-world).

## How to get the jar built
**Option A (best): Claude Code on your PC.** Open this folder in Claude Code and paste:
> Build this Forge 1.20.1 mod with Gradle (Java 17; set up the Gradle wrapper or use Gradle 8.1.1).
> Fix any compile errors without changing the design. Then copy the jar from build/libs into my
> Home profile's mods folder, start the game, and run the "Quick test" in README.md.

**Option B: GitHub.** Free repo, upload this folder (keep `.github`), run the **build** action in the Actions tab,
download the `relic_limiter-jar` artifact.

**Option C: Forge MDK.** Download the 1.20.1-47.4.13 MDK, delete its example code, copy this folder's
`src`, `build.gradle`, `gradle.properties` over it, run `gradlew build`.

## NOT built yet
- **Player-to-player trade** (10 seconds, standing still).
- **Bundling the Relic Bench recipes inside the mod** so other players have them (you said this comes last).

## Known limits (honest list)
- It relies on private names inside other mods (ArcaneVortex `ACTIVE`, Railgun `ACTIVE_STRIKES`, Black Sun's event entity).
  If an update renames them, the log says `[Relic Limiter] Could not connect...` and `/relic status` shows it.
- A cancelled Railgun shot may still play its beam effect or sound on screens (the effect packet goes out before the shot is cancelled), but it deals no damage and destroys nothing.
- After its shot is used the Railgun item still exists (it just can't fire) until an admin runs `/relic reset`.
- "Locked" blocks dropping and tossing. A survival player could still put a locked relic in a chest.
- A relic waiting for a free slot shows up as a message, not a floating item.
- A `/give` to a survival player claims the relic; creative and spectator players never claim. Use `/relic off` for testing.
- Changing "Black Sun uses" in the panel applies to the next Black Sun that is forged.
