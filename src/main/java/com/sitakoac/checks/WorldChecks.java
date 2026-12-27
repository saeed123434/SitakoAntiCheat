package com.sitakoac.checks;

import com.sitakoac.engine.ExemptionManager;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.model.CheckType;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Locale;

/**
 * 4 World Checks (SafeWalkA, ScaffoldA, FastPlaceA, FastBreakA)
 * calibrated to allow Slimefun/EcoEnchants drills & insta-mine blocks without false flags.
 */
public final class WorldChecks {

    private final ExemptionManager exemptions;
    private final ViolationEngine violations;

    public WorldChecks(ExemptionManager exemptions, ViolationEngine violations) {
        this.exemptions = exemptions;
        this.violations = violations;
    }

    /**
     * SafeWalkA: Detects repeated abrupt stops right on a cliff edge while moving without sneaking.
     */
    public void handleMoveSafeWalk(Player p, PlayerPhysicsState st, Location to) {
        if (!violations.isCheckEnabled(CheckType.SAFEWALKA)) return;
        if (exemptions.isMovementExempt(p, st) || exemptions.isServerLagging()) return;

        if (!st.serverOnGround || p.isSneaking()) {
            st.safeWalkEdgeStreak = Math.max(0, st.safeWalkEdgeStreak - 1);
            return;
        }

        // Detect walking at normal speed then snapping to ~0 horizontal delta right on a block overhang
        if (st.lastDeltaXZ > 0.16 && st.deltaXZ < 0.015 && isAtBridgeEdge(to)) {
            st.safeWalkEdgeStreak++;
            if (st.safeWalkEdgeStreak >= 4) {
                st.safeWalkEdgeStreak = 1;
                violations.flag(p, st, CheckType.SAFEWALKA, 1.5,
                        String.format(Locale.ROOT, "sneaklessEdgeStop lastXZ=%.3f curXZ=%.4f", st.lastDeltaXZ, st.deltaXZ));
            }
        } else if (st.deltaXZ > 0.10) {
            st.safeWalkEdgeStreak = Math.max(0, st.safeWalkEdgeStreak - 1);
        }
    }

    public void handleBlockPlace(BlockPlaceEvent event, Player p, PlayerPhysicsState st) {
        if (exemptions.isGloballyBypassed(p, st) || exemptions.isServerLagging()) return;
        long now = System.currentTimeMillis();

        // 1. FastPlaceA (> 12 blocks/sec)
        if (violations.isCheckEnabled(CheckType.FASTPLACEA)) {
            st.placeTimesMs.addLast(now);
            while (st.placeTimesMs.size() > 20) st.placeTimesMs.removeFirst();
            int rate = 0;
            for (long t : st.placeTimesMs) {
                if (now - t <= 1000L) rate++;
            }
            if (rate > 13) {
                var res = violations.flag(p, st, CheckType.FASTPLACEA, 1.25, "placeRate=" + rate + "/s");
                if (res.shouldCancel()) event.setCancelled(true);
            }
        }

        // 2. ScaffoldA (Placing blocks directly under feet while looking straight/up OR sprint-bridging without sneaking)
        if (violations.isCheckEnabled(CheckType.SCAFFOLDA)) {
            Block placed = event.getBlockPlaced();
            Location pLoc = p.getLocation();
            int px = (int) Math.floor(pLoc.getX());
            int py = (int) Math.floor(pLoc.getY());
            int pz = (int) Math.floor(pLoc.getZ());

            boolean placedUnderFeet = placed.getY() == py - 1
                    && Math.abs(placed.getX() - px) <= 1
                    && Math.abs(placed.getZ() - pz) <= 1
                    && placed.getRelative(BlockFace.DOWN).getType().isAir();

            if (placedUnderFeet) {
                float pitch = pLoc.getPitch();
                // Impossible look pitch (looking straight ahead/up while placing block beneath feet over void/air)
                if (pitch < 32.0f) {
                    var res = violations.flag(p, st, CheckType.SCAFFOLDA, 2.0,
                            String.format(Locale.ROOT, "impossiblePitch=%.1f° underFeet", pitch));
                    if (res.shouldCancel()) event.setCancelled(true);
                    return;
                }
                // Rapid sprint-bridging without sneaking and near-zero head rotation
                if (p.isSprinting() && !p.isSneaking() && st.deltaXZ > 0.24 && Math.abs(st.deltaYaw) < 0.8f) {
                    st.scaffoldStreak++;
                    if (st.scaffoldStreak >= 4) {
                        st.scaffoldStreak = 1;
                        var res = violations.flag(p, st, CheckType.SCAFFOLDA, 1.5,
                                String.format(Locale.ROOT, "sprintBridge xz=%.3f pitch=%.1f°", st.deltaXZ, pitch));
                        if (res.shouldCancel()) event.setCancelled(true);
                    }
                } else {
                    st.scaffoldStreak = Math.max(0, st.scaffoldStreak - 1);
                }
            }
        }
    }

    public void handleBlockBreak(BlockBreakEvent event, Player p, PlayerPhysicsState st) {
        if (!violations.isCheckEnabled(CheckType.FASTBREAKA)) return;
        if (exemptions.isGloballyBypassed(p, st) || exemptions.isServerLagging()) return;

        ItemStack tool = p.getInventory().getItemInMainHand();
        // Exempt custom Slimefun / EcoEnchants / SitakoItems drills & veinminers!
        if (ExemptionManager.hasCustomPluginAbilityItem(tool)) return;

        Material mat = event.getBlock().getType();
        float hardness = mat.getHardness();
        if (hardness < 1.5f) return; // Insta-mine or soft blocks (dirt, glass, netherrack, leaves)

        long now = System.currentTimeMillis();
        long elapsedMs = st.blockBreakStartMs > 0L ? (now - st.blockBreakStartMs) : 9999L;
        st.blockBreakStartMs = 0L;

        // Calculate conservative minimum legit break time (accounting for Efficiency + Haste)
        int eff = tool.getEnchantmentLevel(Enchantment.DIG_SPEED);
        PotionEffect haste = p.getPotionEffect(PotionEffectType.FAST_DIGGING);
        int hasteLvl = haste != null ? (haste.getAmplifier() + 1) : 0;

        // With Efficiency V + Haste II, stone/ores can instamine — only flag tough blocks like obsidian / ancient debris
        double speedMult = 9.0 + (eff > 0 ? (eff * eff + 1.0) : 0.0);
        speedMult *= (1.0 + 0.25 * hasteLvl);
        double expectedMs = ((hardness * 1.5) / speedMult) * 1000.0;
        double minLegitMs = expectedMs * 0.45; // Generous 55% margin against ping/lag

        if (minLegitMs > 400.0 && elapsedMs < minLegitMs) {
            double buf = st.incBuffer(CheckType.FASTBREAKA, 1.0);
            if (buf >= 2.0) {
                var res = violations.flag(p, st, CheckType.FASTBREAKA, 1.5,
                        String.format(Locale.ROOT, "block=%s elapsed=%dms min=%.0fms", mat.name(), elapsedMs, minLegitMs));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.FASTBREAKA, 0.35);
        }
    }

    private static boolean isAtBridgeEdge(Location loc) {
        if (loc.getWorld() == null) return false;
        int bx = (int) Math.floor(loc.getX());
        int by = (int) Math.floor(loc.getY() - 0.15);
        int bz = (int) Math.floor(loc.getZ());
        // Player center is over air, but bounding box corner still catches edge of adjacent block
        Block centerBelow = loc.getWorld().getBlockAt(bx, by, bz);
        if (!centerBelow.getType().isAir()) return false;
        // Must have a real drop (>= 2 blocks of air below)
        return loc.getWorld().getBlockAt(bx, by - 1, bz).getType().isAir();
    }
}
