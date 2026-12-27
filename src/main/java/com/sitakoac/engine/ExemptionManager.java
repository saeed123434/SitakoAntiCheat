package com.sitakoac.engine;

import com.sitakoac.SitakoAntiCheatPlugin;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffectType;

/**
 * Zero-false-positive exemption & server-plugin compatibility engine tailored for Sitako Survival:
 * Essentials /fly, SitakoElevator, JumpPads, Slimefun jetpacks/tools, EcoEnchants, SitakoItems,
 * AuraSkills speed attributes, GSit/Crawling, BetterRTP/SitakoSpawn teleports, and high ping/low TPS.
 */
public final class ExemptionManager {

    private final SitakoAntiCheatPlugin plugin;

    public ExemptionManager(SitakoAntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isGloballyBypassed(Player p, PlayerPhysicsState st) {
        if (p == null || !p.isOnline()) return true;
        if (st != null && st.testMode) return false; // Admin explicitly testing detections on themselves!
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return true;
        if (plugin != null && plugin.getConfig().getBoolean("settings.bypass-permission-enabled", false)
                && p.hasPermission("sitakoac.bypass")) {
            return true;
        }
        return false;
    }

    public boolean isServerLagging() {
        if (plugin == null) return false;
        double minTps = plugin.getConfig().getDouble("settings.min-tps", 17.5);
        double[] tps = Bukkit.getTPS();
        return tps.length > 0 && tps[0] < minTps;
    }

    public boolean isMovementExempt(Player p, PlayerPhysicsState st) {
        if (isGloballyBypassed(p, st)) return true;
        long now = System.currentTimeMillis();
        if (now - st.joinTimeMs < 3500L) return true;
        if (now < st.teleportGraceUntilMs) return true;
        if (p.getAllowFlight() || p.isFlying() || now < st.flightGraceUntilMs) return true;
        if (p.isGliding() || p.isRiptiding() || now < st.glideGraceUntilMs) return true;
        if (p.isInsideVehicle() || p.isSleeping() || p.isDead()) return true;
        if (p.getPose() == Pose.SWIMMING && p.isInWater()) return true;
        return false;
    }

    public boolean hasActiveVelocity(PlayerPhysicsState st) {
        return System.currentTimeMillis() < st.velocityGraceUntilMs;
    }

    public boolean hasFlightOrGlideEffects(Player p) {
        return p.hasPotionEffect(PotionEffectType.LEVITATION)
                || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || p.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE);
    }

    public double pingAllowanceFactor(Player p) {
        int ping = Math.max(0, p.getPing());
        int highPing = plugin != null ? plugin.getConfig().getInt("settings.high-ping-ms", 150) : 150;
        if (ping <= highPing) return 1.0;
        return Math.min(1.65, 1.0 + ((ping - highPing) / 400.0));
    }

    /**
     * Detects custom Slimefun / SitakoItems / EcoEnchants multi-block drills, jetpacks, or AoE weapons
     * by inspecting persistent data container namespaces cleanly with zero hard dependency.
     */
    public static boolean hasCustomPluginAbilityItem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        for (NamespacedKey key : meta.getPersistentDataContainer().getKeys()) {
            String ns = key.getNamespace();
            String k = key.getKey();
            if (ns.equals("slimefun") || k.contains("slimefun")
                    || ns.equals("sitakoitems")
                    || ns.equals("ecoenchants")
                    || ns.equals("libreforge")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Accurate server-side bounding-box ground check (never blindly trusts client onGround flag!).
     */
    public static boolean isServerOnGround(Location loc) {
        if (loc == null || loc.getWorld() == null) return true;
        double y = loc.getY() - 0.08;
        double[] offsets = {-0.32, 0.0, 0.32};
        for (double dx : offsets) {
            for (double dz : offsets) {
                Block b = loc.getWorld().getBlockAt(
                        (int) Math.floor(loc.getX() + dx),
                        (int) Math.floor(y),
                        (int) Math.floor(loc.getZ() + dz)
                );
                Material m = b.getType();
                if (!m.isAir() && !b.isLiquid() && m != Material.COBWEB
                        && m != Material.VINE && m != Material.LADDER && m != Material.SCAFFOLDING) {
                    return true;
                }
                // Check 0.55 below for fences, walls, and slabs/stairs edge steps
                Block below = loc.getWorld().getBlockAt(
                        (int) Math.floor(loc.getX() + dx),
                        (int) Math.floor(loc.getY() - 0.55),
                        (int) Math.floor(loc.getZ() + dz)
                );
                String name = below.getType().name();
                if (name.contains("FENCE") || name.contains("WALL") || name.contains("SHULKER") || name.contains("SLIME")) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isNearSpecialBlock(Location loc, String keyword) {
        if (loc == null || loc.getWorld() == null) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Material m = loc.getWorld().getBlockAt(
                            (int) Math.floor(loc.getX()) + dx,
                            (int) Math.floor(loc.getY()) + dy,
                            (int) Math.floor(loc.getZ()) + dz
                    ).getType();
                    if (m.name().contains(keyword)) return true;
                }
            }
        }
        return false;
    }

    public static boolean isInLiquidOrClimbable(Player p, Location loc) {
        if (p.isInWater() || p.isInLava() || p.isClimbing()) return true;
        if (loc == null || loc.getWorld() == null) return false;
        for (int dy = -1; dy <= 1; dy++) {
            Block b = loc.getWorld().getBlockAt(
                    (int) Math.floor(loc.getX()),
                    (int) Math.floor(loc.getY()) + dy,
                    (int) Math.floor(loc.getZ())
            );
            Material m = b.getType();
            if (b.isLiquid() || m == Material.BUBBLE_COLUMN || m == Material.LADDER
                    || m == Material.VINE || m == Material.SCAFFOLDING
                    || m == Material.TWISTING_VINES || m == Material.WEEPING_VINES
                    || m == Material.COBWEB || m == Material.HONEY_BLOCK || m == Material.POWDER_SNOW) {
                return true;
            }
        }
        return false;
    }
}
