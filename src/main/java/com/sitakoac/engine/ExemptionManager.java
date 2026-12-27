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
 * SitakoSpecialItems, AuraSkills speed attributes, GSit, BetterRTP/SitakoSpawn teleports, and high ping/low TPS.
 */
public final class ExemptionManager {

    private final SitakoAntiCheatPlugin plugin;

    public ExemptionManager(SitakoAntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isGloballyBypassed(Player p, PlayerPhysicsState st) {
        if (p == null || !p.isOnline()) return true;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return true;
        if (st != null && st.testMode) return false; // Admin explicitly testing detections on themselves!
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

    /**
     * Movement exemption check.
     * IMPORTANT: Does NOT blindly exempt players merely because {@code p.getAllowFlight()} is true while walking
     * on the ground (e.g. Elite+/Staff with /fly available but OFF). Only actively flying with server permission
     * ({@code p.isFlying() && p.getAllowFlight()}) is exempt!
     */
    public boolean isMovementExempt(Player p, PlayerPhysicsState st) {
        if (isGloballyBypassed(p, st)) return true;
        long now = System.currentTimeMillis();
        if (now - st.joinTimeMs < 3000L) return true;
        if (now < st.teleportGraceUntilMs) return true;
        if ((p.isFlying() && p.getAllowFlight()) || now < st.flightGraceUntilMs) return true;
        if (p.isRiptiding() || now < st.glideGraceUntilMs) return true;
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
        return Math.min(1.55, 1.0 + ((ping - highPing) / 450.0));
    }

    /**
     * Detects custom Slimefun / SitakoItems / SitakoSpecialItems / EcoEnchants multi-block drills,
     * Trench Pickaxes, Builder's Wands, jetpacks, or AoE weapons via PDC namespaces.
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
                    || ns.equals("sitakospecialitems")
                    || ns.equals("sitakomines")
                    || ns.equals("ecoenchants")
                    || ns.equals("libreforge")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks if player is wearing a Slimefun / custom jetpack chestplate (exempt from Fly checks).
     */
    public static boolean isWearingCustomFlightArmor(Player p) {
        ItemStack chest = p.getInventory().getChestplate();
        return hasCustomPluginAbilityItem(chest);
    }

    /**
     * Accurate server-side bounding-box ground check using real block collision ({@code !block.isPassable()}).
     * Never treats grass, flowers, torches, signs, rails, or air as solid ground!
     */
    public static boolean isServerOnGround(Location loc) {
        if (loc == null || loc.getWorld() == null) return true;
        double yFeet = loc.getY() - 0.06;
        double[] offsets = {-0.30, 0.0, 0.30};
        for (double dx : offsets) {
            for (double dz : offsets) {
                Block b = loc.getWorld().getBlockAt(
                        (int) Math.floor(loc.getX() + dx),
                        (int) Math.floor(yFeet),
                        (int) Math.floor(loc.getZ() + dz)
                );
                Material m = b.getType();
                if (!b.isPassable() && !b.isLiquid() && m != Material.COBWEB
                        && m != Material.VINE && m != Material.LADDER && m != Material.SCAFFOLDING) {
                    return true;
                }
                // Tall 1.5-block collision boxes (fences & walls)
                Block below = loc.getWorld().getBlockAt(
                        (int) Math.floor(loc.getX() + dx),
                        (int) Math.floor(loc.getY() - 0.52),
                        (int) Math.floor(loc.getZ() + dz)
                );
                if (!below.isPassable()) {
                    String name = below.getType().name();
                    if (name.contains("FENCE") || name.contains("WALL")) {
                        return true;
                    }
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
