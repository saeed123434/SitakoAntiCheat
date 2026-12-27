package com.sitakoac.checks;

import com.sitakoac.engine.ExemptionManager;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.model.CheckType;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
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
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Locale;

/**
 * 7 World Checks (FastBreakA, NukerA, FastPlaceA, ScaffoldA, TowerA, ReachBlockA, SafeWalkA)
 * using exact vanilla break-time physics, PacketMine detection, same-tick burst guards, and wall raytracing,
 * while cleanly exempting Slimefun / EcoEnchants / SitakoItems / SitakoSpecialItems custom tools.
 */
public final class WorldChecks {

    private static final BlockFace[] CARDINAL_6 = {
            BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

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
        if (ExemptionManager.hasCustomPluginAbilityItem(event.getItemInHand())) return;

        long now = System.currentTimeMillis();
        int currentTick = Bukkit.getCurrentTick();
        Block placed = event.getBlockPlaced();
        double pingFactor = exemptions.pingAllowanceFactor(p);

        // 1. ReachBlockA (Placement reach > 5.4 blocks + GhostHand through opaque wall)
        if (violations.isCheckEnabled(CheckType.REACHBLOCKA)) {
            if (checkBlockReachAndWall(p, st, placed, pingFactor, "place")) {
                event.setCancelled(true);
                return;
            }
        }

        // 2. FastPlaceA (Same-tick multi-place + sub-75ms burst + >9 blocks/sec)
        if (violations.isCheckEnabled(CheckType.FASTPLACEA)) {
            if (currentTick == st.lastPlaceTick) {
                st.sameTickPlaceCount++;
                if (st.sameTickPlaceCount >= 1) {
                    var res = violations.flag(p, st, CheckType.FASTPLACEA, 2.0,
                            "sameTickPlace count=" + (st.sameTickPlaceCount + 1));
                    if (res.shouldCancel()) {
                        event.setCancelled(true);
                        return;
                    }
                }
            } else {
                st.sameTickPlaceCount = 0;
                st.lastPlaceTick = currentTick;
            }

            long dt = st.lastPlaceMs > 0L ? (now - st.lastPlaceMs) : 999L;
            st.lastPlaceMs = now;
            if (dt < 75L) {
                st.fastPlaceBurstStreak++;
                if (st.fastPlaceBurstStreak >= 3) {
                    st.fastPlaceBurstStreak = 1;
                    var res = violations.flag(p, st, CheckType.FASTPLACEA, 1.75,
                            "rapidPlaceInterval=" + dt + "ms");
                    if (res.shouldCancel()) {
                        event.setCancelled(true);
                        return;
                    }
                }
            } else if (dt > 140L) {
                st.fastPlaceBurstStreak = Math.max(0, st.fastPlaceBurstStreak - 1);
            }

            st.placeTimesMs.addLast(now);
            while (st.placeTimesMs.size() > 24) st.placeTimesMs.removeFirst();
            int rate = countWithinWindow(st.placeTimesMs, now, 1000L);
            int maxRate = (int) Math.round(9.0 * Math.min(1.3, pingFactor));
            if (rate > maxRate) {
                var res = violations.flag(p, st, CheckType.FASTPLACEA, 1.5,
                        "placeRate=" + rate + "/s max=" + maxRate);
                if (res.shouldCancel()) {
                    event.setCancelled(true);
                    return;
                }
            }
        }

        // 3. TowerA (Vertical pillaring underfoot faster than vanilla jump+place ~350-400ms)
        if (violations.isCheckEnabled(CheckType.TOWERA) && !p.isFlying() && !exemptions.hasActiveVelocity(st)) {
            Location pLoc = p.getLocation();
            boolean directlyUnder = placed.getX() == pLoc.getBlockX()
                    && placed.getZ() == pLoc.getBlockZ()
                    && placed.getY() == pLoc.getBlockY() - 1;
            if (directlyUnder) {
                long towerDt = st.lastTowerPlaceMs > 0L ? (now - st.lastTowerPlaceMs) : 9999L;
                boolean stackedUp = placed.getX() == st.lastTowerX
                        && placed.getZ() == st.lastTowerZ
                        && placed.getY() == st.lastTowerY + 1;
                if (stackedUp && towerDt < 245L) {
                    st.towerStreak++;
                    if (st.towerStreak >= 2) {
                        var res = violations.flag(p, st, CheckType.TOWERA, 2.0,
                                String.format(Locale.ROOT, "fastTower dt=%dms streak=%d", towerDt, st.towerStreak));
                        if (res.shouldCancel()) {
                            event.setCancelled(true);
                            return;
                        }
                    }
                } else if (towerDt > 600L || !stackedUp) {
                    st.towerStreak = 0;
                }
                st.lastTowerX = placed.getX();
                st.lastTowerY = placed.getY();
                st.lastTowerZ = placed.getZ();
                st.lastTowerPlaceMs = now;
            }
        }

        // 4. ScaffoldA (AirPlace + Impossible pitch underfoot + Sprint-bridging)
        if (violations.isCheckEnabled(CheckType.SCAFFOLDA)) {
            // AirPlace: block placed with zero adjacent solid/non-air supporting blocks
            Block against = event.getBlockAgainst();
            if (against.isEmpty() || against.isLiquid()) {
                boolean hasNeighbor = false;
                for (BlockFace face : CARDINAL_6) {
                    Block rel = placed.getRelative(face);
                    if (!rel.isEmpty() && !rel.isLiquid()) {
                        hasNeighbor = true;
                        break;
                    }
                }
                if (!hasNeighbor) {
                    var res = violations.flag(p, st, CheckType.SCAFFOLDA, 2.5, "airPlace against=" + against.getType());
                    if (res.shouldCancel()) event.setCancelled(true);
                    return;
                }
            }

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
                if (pitch < 34.0f) {
                    var res = violations.flag(p, st, CheckType.SCAFFOLDA, 2.0,
                            String.format(Locale.ROOT, "impossiblePitch=%.1f° underFeet", pitch));
                    if (res.shouldCancel()) event.setCancelled(true);
                    return;
                }
                if (p.isSprinting() && !p.isSneaking() && st.deltaXZ > 0.24 && Math.abs(st.deltaYaw) < 0.8f) {
                    st.scaffoldStreak++;
                    if (st.scaffoldStreak >= 3) {
                        st.scaffoldStreak = 1;
                        var res = violations.flag(p, st, CheckType.SCAFFOLDA, 1.75,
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
        if (exemptions.isGloballyBypassed(p, st) || exemptions.isServerLagging()) return;

        ItemStack tool = p.getInventory().getItemInMainHand();
        // Exempt custom Slimefun / EcoEnchants / SitakoItems / SitakoSpecialItems multi-block drills & veinminers
        if (ExemptionManager.hasCustomPluginAbilityItem(tool)) {
            st.resetDigTarget();
            return;
        }

        Block block = event.getBlock();
        Material mat = block.getType();
        double pingFactor = exemptions.pingAllowanceFactor(p);
        long now = System.currentTimeMillis();
        int currentTick = Bukkit.getCurrentTick();

        // 1. ReachBlockA (Break reach > 5.4 blocks + GhostHand breaking through opaque wall)
        if (violations.isCheckEnabled(CheckType.REACHBLOCKA)) {
            if (checkBlockReachAndWall(p, st, block, pingFactor, "break")) {
                event.setCancelled(true);
                st.resetDigTarget();
                return;
            }
        }

        // Compute true vanilla break time (ms) for this exact block + tool + enchants + effects + environment
        int eff = tool.getEnchantmentLevel(Enchantment.DIG_SPEED);
        PotionEffect haste = p.getPotionEffect(PotionEffectType.FAST_DIGGING);
        int hasteLvl = haste != null ? (haste.getAmplifier() + 1) : 0;
        PotionEffect fatigue = p.getPotionEffect(PotionEffectType.SLOW_DIGGING);
        int fatigueLvl = fatigue != null ? (fatigue.getAmplifier() + 1) : 0;

        ItemStack helmet = p.getInventory().getHelmet();
        boolean hasAquaAffinity = helmet != null && helmet.getEnchantmentLevel(Enchantment.WATER_WORKER) > 0;
        boolean inWaterNoAqua = p.isInWater() && !hasAquaAffinity;
        boolean correctTool = block.isPreferredTool(tool);
        double expectedMs = computeVanillaBreakTimeMs(
                mat, tool.getType(), correctTool, eff, hasteLvl, fatigueLvl, inWaterNoAqua, st.serverOnGround
        );
        boolean isInstamine = expectedMs <= 60.0;

        // 2. NukerA (Same-tick multi-break & >12 non-instamine breaks/sec)
        if (violations.isCheckEnabled(CheckType.NUKERA) && !isInstamine) {
            if (currentTick == st.lastBreakTick) {
                st.sameTickBreakCount++;
                if (st.sameTickBreakCount >= 1) {
                    var res = violations.flag(p, st, CheckType.NUKERA, 2.5,
                            "sameTickNuker blocks=" + (st.sameTickBreakCount + 1) + " mat=" + mat.name());
                    if (res.shouldCancel()) {
                        event.setCancelled(true);
                        st.resetDigTarget();
                        return;
                    }
                }
            } else {
                st.sameTickBreakCount = 0;
                st.lastBreakTick = currentTick;
            }

            st.breakTimesMs.addLast(now);
            while (st.breakTimesMs.size() > 24) st.breakTimesMs.removeFirst();
            int breakRate = countWithinWindow(st.breakTimesMs, now, 1000L);
            if (breakRate > 12) {
                var res = violations.flag(p, st, CheckType.NUKERA, 2.0,
                        "nukerRate=" + breakRate + "/s mat=" + mat.name());
                if (res.shouldCancel()) {
                    event.setCancelled(true);
                    st.resetDigTarget();
                    return;
                }
            }
        }

        // 3. FastBreakA (PacketMine / InstantBreak missing BlockDamage + FastBreak elapsed time check)
        if (violations.isCheckEnabled(CheckType.FASTBREAKA) && expectedMs >= 220.0) {
            boolean matchesDigTarget = st.blockBreakStartMs > 0L
                    && st.diggingWorld != null
                    && st.diggingWorld.equals(block.getWorld().getName())
                    && st.diggingBlockX == block.getX()
                    && st.diggingBlockY == block.getY()
                    && st.diggingBlockZ == block.getZ();

            // PacketMine / InstantBreak: broke a solid block (>= 350ms vanilla time) with NO matching dig start!
            if (!matchesDigTarget) {
                if (expectedMs >= 350.0) {
                    double buf = st.incBuffer(CheckType.FASTBREAKA, 1.5);
                    if (buf >= 1.5) {
                        var res = violations.flag(p, st, CheckType.FASTBREAKA, 2.25,
                                String.format(Locale.ROOT, "packetMine block=%s expected=%.0fms (no dig start)", mat.name(), expectedMs));
                        if (res.shouldCancel()) event.setCancelled(true);
                    }
                }
                st.resetDigTarget();
                return;
            }

            long elapsedMs = now - st.blockBreakStartMs;
            st.resetDigTarget();

            // Tolerance scales cleanly with high ping so Iranian players never false-flag
            double minLegitMs = expectedMs * (0.62 / Math.min(1.35, pingFactor));
            if (elapsedMs < minLegitMs) {
                double ratio = expectedMs / Math.max(1.0, elapsedMs);
                double buf = st.incBuffer(CheckType.FASTBREAKA, ratio > 2.2 ? 1.5 : 1.0);
                if (buf >= 1.5) {
                    var res = violations.flag(p, st, CheckType.FASTBREAKA, ratio > 2.5 ? 2.25 : 1.75,
                            String.format(Locale.ROOT, "block=%s elapsed=%dms min=%.0fms exp=%.0fms",
                                    mat.name(), elapsedMs, minLegitMs, expectedMs));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
            } else {
                st.decayBuffer(CheckType.FASTBREAKA, 0.35);
            }
        } else {
            st.resetDigTarget();
        }
    }

    private boolean checkBlockReachAndWall(Player p, PlayerPhysicsState st, Block block, double pingFactor, String action) {
        Location eye = p.getEyeLocation();
        Vector center = block.getLocation().toVector().add(new Vector(0.5, 0.5, 0.5));
        double dist = eye.toVector().distance(center);
        double maxReach = 5.45 + ((pingFactor - 1.0) * 0.75);

        if (dist > maxReach && dist < 20.0) {
            double buf = st.incBuffer(CheckType.REACHBLOCKA, 1.5);
            if (buf >= 1.5) {
                var res = violations.flag(p, st, CheckType.REACHBLOCKA, 2.0,
                        String.format(Locale.ROOT, "%sReach=%.2f max=%.2f", action, dist, maxReach));
                return res.shouldCancel();
            }
            return false;
        }

        // GhostHand / Wall-Break: check direct ray from eye to target block center (ignore if close < 1.8 blocks)
        if (dist > 1.85) {
            Vector dir = center.clone().subtract(eye.toVector());
            RayTraceResult hit = p.getWorld().rayTraceBlocks(eye, dir, dist - 0.15, FluidCollisionMode.NEVER, true);
            if (hit != null && hit.getHitBlock() != null && !hit.getHitBlock().equals(block)
                    && hit.getHitBlock().getType().isOccluding() && isFullOpaqueCube(hit.getHitBlock().getType())) {
                // Verify at least 1 corner isn't clearly visible before flagging (prevents edge-peek false positives!)
                if (!canSeeAnyBlockCorner(p, eye, block)) {
                    double buf = st.incBuffer(CheckType.REACHBLOCKA, 1.0);
                    if (buf >= 2.0) {
                        var res = violations.flag(p, st, CheckType.REACHBLOCKA, 2.0,
                                action + "ThroughWall behind=" + hit.getHitBlock().getType().name());
                        return res.shouldCancel();
                    }
                }
                return false;
            }
        }

        st.decayBuffer(CheckType.REACHBLOCKA, 0.35);
        return false;
    }

    private static boolean canSeeAnyBlockCorner(Player p, Location eye, Block target) {
        double[][] corners = {
                {0.08, 0.08, 0.08}, {0.92, 0.08, 0.08}, {0.08, 0.92, 0.08}, {0.92, 0.92, 0.08},
                {0.08, 0.08, 0.92}, {0.92, 0.08, 0.92}, {0.08, 0.92, 0.92}, {0.92, 0.92, 0.92}
        };
        double bx = target.getX(), by = target.getY(), bz = target.getZ();
        for (double[] c : corners) {
            Vector pt = new Vector(bx + c[0], by + c[1], bz + c[2]);
            Vector dir = pt.clone().subtract(eye.toVector());
            double d = dir.length();
            if (d < 0.05) return true;
            RayTraceResult r = p.getWorld().rayTraceBlocks(eye, dir, d - 0.05, FluidCollisionMode.NEVER, true);
            if (r == null || r.getHitBlock() == null || r.getHitBlock().equals(target) || !r.getHitBlock().getType().isOccluding()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFullOpaqueCube(Material m) {
        if (!m.isSolid() || !m.isOccluding()) return false;
        String n = m.name();
        return !n.contains("SLAB") && !n.contains("STAIRS") && !n.contains("DOOR")
                && !n.contains("GLASS") && !n.contains("FENCE") && !n.contains("LEAVES");
    }

    // -------------------------------------------------------------------------
    // Pure Vanilla Minecraft Break-Time Formula (Unit-Tested!)
    // -------------------------------------------------------------------------

    /**
     * Computes exact vanilla Minecraft block break time in milliseconds.
     * Matches Mojang's BlockBehaviour#getDestroyProgress math!
     */
    public static double computeVanillaBreakTimeMs(
            Material blockMat,
            Material toolMat,
            boolean correctTool,
            int efficiencyLevel,
            int hasteLevel,
            int miningFatigueLevel,
            boolean inWaterNoAqua,
            boolean onGround
    ) {
        return computeVanillaBreakTimeMs(
                blockMat.getHardness(), blockMat, toolMat, correctTool,
                efficiencyLevel, hasteLevel, miningFatigueLevel, inWaterNoAqua, onGround);
    }

    /**
     * Pure hardness-based overload (allows deterministic unit testing without Bukkit server bootstrap).
     */
    public static double computeVanillaBreakTimeMs(
            float hardness,
            Material blockMat,
            Material toolMat,
            boolean correctTool,
            int efficiencyLevel,
            int hasteLevel,
            int miningFatigueLevel,
            boolean inWaterNoAqua,
            boolean onGround
    ) {
        if (hardness <= 0.0f) return 0.0; // Insta-break (flowers, torches, slime, TNT, etc.)

        double speed = correctTool ? toolBaseSpeed(toolMat, blockMat) : 1.0;
        if (speed > 1.0 && efficiencyLevel > 0) {
            speed += (efficiencyLevel * efficiencyLevel + 1.0);
        }
        if (hasteLevel > 0) {
            speed *= (1.0 + 0.2 * hasteLevel);
        }
        if (miningFatigueLevel > 0) {
            double mult = switch (miningFatigueLevel) {
                case 1 -> 0.3;
                case 2 -> 0.09;
                case 3 -> 0.0027;
                default -> 0.00081;
            };
            speed *= mult;
        }
        if (inWaterNoAqua) speed /= 5.0;
        if (!onGround) speed /= 5.0;

        double divisor = correctTool ? 30.0 : 100.0;
        double damagePerTick = speed / hardness / divisor;
        if (damagePerTick >= 1.0) return 0.0; // Vanilla instamine (e.g. Eff V + Haste II on Stone)
        int ticks = (int) Math.ceil(1.0 / damagePerTick);
        return ticks * 50.0;
    }

    public static double toolBaseSpeed(Material tool, Material block) {
        if (tool == null) return 1.0;
        String t = tool.name();
        if (tool == Material.SHEARS) {
            if (block.name().contains("WOOL")) return 5.0;
            if (block == Material.COBWEB || block.name().contains("LEAVES")) return 15.0;
            return 2.0;
        }
        if (t.endsWith("_SWORD")) {
            return block == Material.COBWEB ? 15.0 : 1.5;
        }
        if (t.startsWith("WOODEN_")) return 2.0;
        if (t.startsWith("STONE_")) return 4.0;
        if (t.startsWith("IRON_")) return 6.0;
        if (t.startsWith("DIAMOND_")) return 8.0;
        if (t.startsWith("NETHERITE_")) return 9.0;
        if (t.startsWith("GOLDEN_")) return 12.0;
        return 1.0;
    }

    private static int countWithinWindow(Iterable<Long> times, long now, long windowMs) {
        int count = 0;
        for (long t : times) {
            if (now - t <= windowMs) count++;
        }
        return count;
    }

    private static boolean isAtBridgeEdge(Location loc) {
        if (loc.getWorld() == null) return false;
        int bx = (int) Math.floor(loc.getX());
        int by = (int) Math.floor(loc.getY() - 0.15);
        int bz = (int) Math.floor(loc.getZ());
        Block centerBelow = loc.getWorld().getBlockAt(bx, by, bz);
        if (!centerBelow.isPassable()) return false;
        return loc.getWorld().getBlockAt(bx, by - 1, bz).isPassable();
    }
}
