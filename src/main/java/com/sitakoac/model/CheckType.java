package com.sitakoac.model;

import org.bukkit.Material;

/**
 * All 18 specialized detection checks across Movement, Combat, and World/Packet families.
 */
public enum CheckType {

    // Movement (8)
    FLYA("Fly (A)", Category.MOVEMENT, Material.FEATHER, 2.0, 5.0, 10.0,
            "Gravity prediction & air hover / glide spoof"),
    FLYB("Fly (B)", Category.MOVEMENT, Material.PHANTOM_MEMBRANE, 2.0, 5.0, 10.0,
            "Mid-air illegal ascent / AirJump / HighJump"),
    SPEEDA("Speed (A)", Category.MOVEMENT, Material.SUGAR, 2.0, 5.0, 10.0,
            "Horizontal speed & friction check (Strafe/Bhop)"),
    JESUSA("Jesus (A)", Category.MOVEMENT, Material.WATER_BUCKET, 2.0, 5.0, 10.0,
            "Liquid surface walking / sprinting over water or lava"),
    STEPA("Step (A)", Category.MOVEMENT, Material.STONE_STAIRS, 2.0, 5.0, 10.0,
            "Instant step-up exceeding vanilla 0.60 block height"),
    NOFALLA("NoFall (A)", Category.MOVEMENT, Material.ANVIL, 2.0, 5.0, 10.0,
            "Server-side fall tracking vs spoofed onGround"),
    PHASEA("Phase (A)", Category.MOVEMENT, Material.IRON_BARS, 2.0, 5.0, 10.0,
            "Solid block clipping / NoClip / VClip"),
    TIMERA("Timer (A)", Category.MOVEMENT, Material.CLOCK, 3.0, 6.0, 10.0,
            "Game speed / move-packet rate token bucket"),

    // Combat (5)
    REACHA("Reach (A)", Category.COMBAT, Material.TRIDENT, 2.0, 5.0, 10.0,
            "3D ray-to-AABB distance with ping backtrack buffer"),
    SILENTAURAA("SilentAura (A)", Category.COMBAT, Material.NETHERITE_SWORD, 2.0, 5.0, 10.0,
            "Hitbox angle, Multi-Aura & silent snap-back rotation"),
    AIMASSISTA("AimAssist (A)", Category.COMBAT, Material.SPYGLASS, 3.0, 6.0, 10.0,
            "Mouse GCD quantization & robotic linear aim tracking"),
    AUTOCLICKERA("AutoClicker (A)", Category.COMBAT, Material.LEVER, 3.0, 6.0, 10.0,
            "Sustained CPS ceiling & low-variance macro intervals"),
    CRITICALSA("Criticals (A)", Category.COMBAT, Material.GOLDEN_AXE, 2.0, 5.0, 10.0,
            "Packet mini-jump critical hit spoofing on ground"),

    // World & Packet (5)
    SAFEWALKA("SafeWalk (A)", Category.WORLD, Material.SCAFFOLDING, 2.0, 5.0, 10.0,
            "Sneakless cliff-edge stops while bridging backwards"),
    SCAFFOLDA("Scaffold (A)", Category.WORLD, Material.BRICKS, 2.0, 5.0, 10.0,
            "Underfoot block placement with impossible pitch/sprint"),
    FASTPLACEA("FastPlace (A)", Category.WORLD, Material.COBBLESTONE, 3.0, 6.0, 10.0,
            "Excessive block placement rate (> 12 blocks/sec)"),
    FASTBREAKA("FastBreak (A)", Category.WORLD, Material.NETHERITE_PICKAXE, 3.0, 6.0, 10.0,
            "Impossible break time vs tool/Efficiency/Haste"),
    BADPACKETSA("BadPackets (A)", Category.WORLD, Material.COMMAND_BLOCK, 1.0, 4.0, 10.0,
            "Impossible pitch (>90°), self-hit, or NaN coordinates");

    public enum Category {
        MOVEMENT, COMBAT, WORLD
    }

    private final String displayName;
    private final Category category;
    private final Material icon;
    private final double defaultSoftVl;
    private final double defaultHardVl;
    private final double defaultMaxVl;
    private final String description;

    CheckType(String displayName, Category category, Material icon,
              double defaultSoftVl, double defaultHardVl, double defaultMaxVl, String description) {
        this.displayName = displayName;
        this.category = category;
        this.icon = icon;
        this.defaultSoftVl = defaultSoftVl;
        this.defaultHardVl = defaultHardVl;
        this.defaultMaxVl = defaultMaxVl;
        this.description = description;
    }

    public String getDisplayName() { return displayName; }
    public Category getCategory() { return category; }
    public Material getIcon() { return icon; }
    public double getDefaultSoftVl() { return defaultSoftVl; }
    public double getDefaultHardVl() { return defaultHardVl; }
    public double getDefaultMaxVl() { return defaultMaxVl; }
    public String getDescription() { return description; }
}
