package com.sitakoac.model;

import org.bukkit.Material;

/**
 * All 26 specialized detection checks across Movement, Combat, and World/Packet families.
 */
public enum CheckType {

    // Movement (12)
    FLYA("Fly (A)", Category.MOVEMENT, Material.FEATHER, 2.0, 5.0, 10.0,
            "Gravity prediction, hover, glide & constant-speed fly"),
    FLYB("Fly (B)", Category.MOVEMENT, Material.PHANTOM_MEMBRANE, 2.0, 5.0, 10.0,
            "Mid-air ascent, sustained climb, AirJump & HighJump"),
    FLYC("Fly (C)", Category.MOVEMENT, Material.ELYTRA, 2.0, 5.0, 10.0,
            "GroundSpoof, ability spoof & sustained zero-fall air time"),
    SPEEDA("Speed (A)", Category.MOVEMENT, Material.SUGAR, 2.0, 5.0, 10.0,
            "Horizontal speed & mid-air friction/strafe check"),
    ELYTRAA("Elytra (A)", Category.MOVEMENT, Material.FIREWORK_ROCKET, 2.0, 5.0, 10.0,
            "ElytraFly constant-altitude/boosted speed without rockets"),
    BOATFLYA("BoatFly (A)", Category.MOVEMENT, Material.OAK_BOAT, 2.0, 5.0, 10.0,
            "Vehicle hover, BoatFly ascent & vehicle speed hacks"),
    JESUSA("Jesus (A)", Category.MOVEMENT, Material.WATER_BUCKET, 2.0, 5.0, 10.0,
            "Liquid surface walking / sprinting over water or lava"),
    STEPA("Step (A)", Category.MOVEMENT, Material.STONE_STAIRS, 2.0, 5.0, 10.0,
            "Instant step-up exceeding vanilla 0.60 block height"),
    NOFALLA("NoFall (A)", Category.MOVEMENT, Material.ANVIL, 2.0, 5.0, 10.0,
            "Server-side fall tracking vs spoofed onGround + real damage"),
    PHASEA("Phase (A)", Category.MOVEMENT, Material.IRON_BARS, 2.0, 5.0, 10.0,
            "Ray-marched solid block clipping, NoClip & VClip"),
    TIMERA("Timer (A)", Category.MOVEMENT, Material.CLOCK, 3.0, 6.0, 10.0,
            "Game speed token bucket & Blink packet-burst detection"),
    INVMOVEA("InvMove (A)", Category.MOVEMENT, Material.CHEST, 2.0, 5.0, 10.0,
            "Walking, sprinting or jumping while an inventory GUI is open"),

    // Combat (7)
    REACHA("Reach (A)", Category.COMBAT, Material.TRIDENT, 2.0, 5.0, 10.0,
            "3D ray-to-AABB distance with ping backtrack buffer"),
    SILENTAURAA("SilentAura (A)", Category.COMBAT, Material.NETHERITE_SWORD, 2.0, 5.0, 10.0,
            "Hitbox angle, Multi-Aura, Wall-Hit & silent snap-back"),
    AIMASSISTA("AimAssist (A)", Category.COMBAT, Material.SPYGLASS, 3.0, 6.0, 10.0,
            "Mouse GCD quantization & robotic linear aim tracking"),
    AUTOCLICKERA("AutoClicker (A)", Category.COMBAT, Material.LEVER, 3.0, 6.0, 10.0,
            "Sustained CPS ceiling & low-variance macro intervals"),
    CRITICALSA("Criticals (A)", Category.COMBAT, Material.GOLDEN_AXE, 2.0, 5.0, 10.0,
            "Packet mini-jump critical hit spoofing on ground"),
    VELOCITYA("Velocity (A)", Category.COMBAT, Material.SHIELD, 2.0, 5.0, 10.0,
            "Anti-Knockback detection vs server-granted velocity"),
    NOSLOWA("NoSlow (A)", Category.COMBAT, Material.GOLDEN_APPLE, 2.0, 5.0, 10.0,
            "Full-speed walking/sprinting while eating, drinking or blocking"),

    // World & Packet (7)
    FASTBREAKA("FastBreak (A)", Category.WORLD, Material.NETHERITE_PICKAXE, 2.0, 5.0, 10.0,
            "Exact vanilla break-time formula + PacketMine/InstantBreak"),
    NUKERA("Nuker (A)", Category.WORLD, Material.TNT, 2.0, 5.0, 10.0,
            "Multi-block same-tick breaking & excessive break-rate bursts"),
    FASTPLACEA("FastPlace (A)", Category.WORLD, Material.COBBLESTONE, 2.0, 5.0, 10.0,
            "Same-tick multi-place, sub-75ms bursts & >9 blocks/sec"),
    SCAFFOLDA("Scaffold (A)", Category.WORLD, Material.BRICKS, 2.0, 5.0, 10.0,
            "Underfoot placement pitch, sprint-bridging & AirPlace"),
    TOWERA("Tower (A)", Category.WORLD, Material.LADDER, 2.0, 5.0, 10.0,
            "Rapid vertical pillaring faster than vanilla jump+place"),
    REACHBLOCKA("ReachBlock (A)", Category.WORLD, Material.ENDER_PEARL, 2.0, 5.0, 10.0,
            "Block break/place reach & GhostHand through solid walls"),
    SAFEWALKA("SafeWalk (A)", Category.WORLD, Material.SCAFFOLDING, 2.0, 5.0, 10.0,
            "Sneakless cliff-edge stops while bridging backwards"),
    BADPACKETSA("BadPackets (A)", Category.WORLD, Material.COMMAND_BLOCK, 1.0, 4.0, 10.0,
            "Impossible pitch (>90°), self-hit, NaN or illegal sprint state");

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
