package com.sitakoac.checks;

import com.sitakoac.engine.ExemptionManager;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.model.CheckType;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Locale;

/**
 * 8 Physics-Predicted Movement Checks (FlyA, FlyB, SpeedA, JesusA, StepA, NoFallA, PhaseA, TimerA)
 * calibrated for Paper 1.20.1 Survival with Slimefun, AuraSkills, EcoEnchants, JumpPads & /fly awareness.
 */
public final class MovementChecks {

    public static final double MC_GRAVITY = 0.08;
    public static final double MC_DRAG_Y = 0.9800000190734863;

    private final ExemptionManager exemptions;
    private final ViolationEngine violations;

    public MovementChecks(ExemptionManager exemptions, ViolationEngine violations) {
        this.exemptions = exemptions;
        this.violations = violations;
    }

    public void handleMove(PlayerMoveEvent event, Player p, PlayerPhysicsState st) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || from.getWorld() == null || !from.getWorld().equals(to.getWorld())) return;

        // 0. BadPacketsA: NaN/Infinite coordinates or impossible pitch (|pitch| > 90.05)
        if (violations.isCheckEnabled(CheckType.BADPACKETSA)) {
            if (!Double.isFinite(to.getX()) || !Double.isFinite(to.getY()) || !Double.isFinite(to.getZ())
                    || Math.abs(to.getPitch()) > 90.05f) {
                event.setCancelled(true);
                violations.flag(p, st, CheckType.BADPACKETSA, 2.5,
                        "Invalid coords/pitch=" + String.format(Locale.ROOT, "%.2f", to.getPitch()));
                return;
            }
        }

        // Update deltas
        st.lastDeltaY = st.deltaY;
        st.lastDeltaXZ = st.deltaXZ;
        st.lastDeltaYaw = st.deltaYaw;
        st.lastDeltaPitch = st.deltaPitch;

        st.deltaX = to.getX() - from.getX();
        st.deltaY = to.getY() - from.getY();
        st.deltaZ = to.getZ() - from.getZ();
        st.deltaXZ = Math.hypot(st.deltaX, st.deltaZ);

        if (st.hasPreviousMove) {
            st.deltaYaw = wrapAngleDelta(to.getYaw() - st.lastYaw);
            st.deltaPitch = to.getPitch() - st.lastPitch;
        }
        st.lastYaw = to.getYaw();
        st.lastPitch = to.getPitch();
        st.hasPreviousMove = true;

        // Record hitbox snapshot for ping-compensated ReachA
        st.recordHitbox(p.getBoundingBox());

        // Update server-side ground & environment counters
        st.lastServerOnGround = st.serverOnGround;
        st.serverOnGround = ExemptionManager.isServerOnGround(to);
        boolean inLiquidOrClimb = ExemptionManager.isInLiquidOrClimbable(p, to);

        if (inLiquidOrClimb) {
            st.liquidTicks = Math.min(40, st.liquidTicks + 2);
            st.climbTicks = p.isClimbing() ? Math.min(40, st.climbTicks + 2) : Math.max(0, st.climbTicks - 1);
            st.airTicks = 0;
            st.serverFallDistance = 0.0;
        } else {
            st.liquidTicks = Math.max(0, st.liquidTicks - 1);
            st.climbTicks = Math.max(0, st.climbTicks - 1);
            if (st.serverOnGround) {
                st.groundTicks++;
                st.airTicks = 0;
                // Record verified safe ground only when not actively violating
                if (st.groundTicks >= 2 && System.currentTimeMillis() > st.setbackLockUntilMs) {
                    st.lastSafeGround = to.clone();
                }
            } else {
                st.airTicks++;
                st.groundTicks = 0;
                if (st.deltaY < 0.0) {
                    st.serverFallDistance += -st.deltaY;
                }
            }
        }

        if (ExemptionManager.isNearSpecialBlock(to, "ICE")) st.iceTicks = 25;
        else st.iceTicks = Math.max(0, st.iceTicks - 1);

        if (ExemptionManager.isNearSpecialBlock(to, "SLIME")) st.slimeTicks = 30;
        else st.slimeTicks = Math.max(0, st.slimeTicks - 1);

        if (ExemptionManager.isNearSpecialBlock(to, "WEB") || ExemptionManager.isNearSpecialBlock(to, "HONEY")) st.webTicks = 15;
        else st.webTicks = Math.max(0, st.webTicks - 1);

        // Enforce active Stage 2 Hard Setback Lock (5/10+)
        long now = System.currentTimeMillis();
        if (now < st.setbackLockUntilMs && st.setbackAnchor != null && !exemptions.isMovementExempt(p, st)) {
            if (st.deltaY > 0.10 || st.deltaXZ > 0.35) {
                Location anchor = st.setbackAnchor.clone();
                anchor.setYaw(to.getYaw());
                anchor.setPitch(to.getPitch());
                event.setTo(anchor);
                return;
            }
        }

        if (exemptions.isMovementExempt(p, st) || exemptions.isServerLagging()) {
            st.serverFallDistance = 0.0;
            return;
        }

        double pingFactor = exemptions.pingAllowanceFactor(p);

        checkTimerA(p, st, now, pingFactor);
        checkFlyA(event, p, st, inLiquidOrClimb, pingFactor);
        checkFlyB(event, p, st, inLiquidOrClimb, pingFactor);
        checkSpeedA(event, p, st, to, inLiquidOrClimb, pingFactor);
        checkJesusA(event, p, st, to, pingFactor);
        checkStepA(event, p, st, to);
        checkNoFallA(p, st, to, inLiquidOrClimb);
        checkPhaseA(event, p, st, from, to);
    }

    // -------------------------------------------------------------------------
    // FlyA: Gravity Prediction (Hover / Glide / Vanilla Fly)
    // -------------------------------------------------------------------------
    private void checkFlyA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.FLYA)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.climbTicks > 0 || st.webTicks > 0 || st.slimeTicks > 0) return;
        if (exemptions.hasFlightOrGlideEffects(p) || exemptions.hasActiveVelocity(st)) return;

        if (st.airTicks >= 7) {
            double predicted = predictNextDeltaY(st.lastDeltaY);
            double diff = st.deltaY - predicted; // positive means defying gravity (hovering or falling too slow)
            double tolerance = 0.095 * pingFactor;

            if (diff > tolerance && Math.abs(st.deltaY) < 0.12 && st.deltaY >= -0.05) {
                double buf = st.incBuffer(CheckType.FLYA, 1.0);
                if (buf >= 3.0) {
                    var res = violations.flag(p, st, CheckType.FLYA, 1.25,
                            String.format(Locale.ROOT, "dY=%.3f pred=%.3f air=%d", st.deltaY, predicted, st.airTicks));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
            } else if (diff > (0.14 * pingFactor) && st.airTicks >= 9) {
                double buf = st.incBuffer(CheckType.FLYA, 1.0);
                if (buf >= 3.0) {
                    var res = violations.flag(p, st, CheckType.FLYA, 1.25,
                            String.format(Locale.ROOT, "glide dY=%.3f pred=%.3f air=%d", st.deltaY, predicted, st.airTicks));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
            } else {
                st.decayBuffer(CheckType.FLYA, 0.35);
            }
        } else {
            st.decayBuffer(CheckType.FLYA, 0.25);
        }
    }

    // -------------------------------------------------------------------------
    // FlyB: Mid-Air Ascent / AirJump / HighJump
    // -------------------------------------------------------------------------
    private void checkFlyB(PlayerMoveEvent event, Player p, PlayerPhysicsState st, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.FLYB)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.climbTicks > 0 || st.slimeTicks > 0) return;
        if (exemptions.hasFlightOrGlideEffects(p) || exemptions.hasActiveVelocity(st)) return;

        int jumpAmp = getPotionAmp(p, PotionEffectType.JUMP);
        double maxJumpY = 0.42 + (jumpAmp * 0.115) + 0.16;

        // 1. Mid-air upward acceleration when already airborne
        if (st.airTicks >= 5 && st.deltaY > 0.08 && st.deltaY > (st.lastDeltaY + 0.04) && !ExemptionManager.isNearSpecialBlock(event.getTo(), "STAIRS")) {
            double buf = st.incBuffer(CheckType.FLYB, 1.0);
            if (buf >= 2.0) {
                var res = violations.flag(p, st, CheckType.FLYB, 1.5,
                        String.format(Locale.ROOT, "midAirAscent dY=%.3f last=%.3f air=%d", st.deltaY, st.lastDeltaY, st.airTicks));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        }
        // 2. Single-tick jump higher than physics allows
        else if (st.deltaY > maxJumpY * pingFactor && st.deltaY < 5.0 && !ExemptionManager.isNearSpecialBlock(event.getTo(), "PISTON")) {
            double buf = st.incBuffer(CheckType.FLYB, 1.0);
            if (buf >= 2.0) {
                var res = violations.flag(p, st, CheckType.FLYB, 1.5,
                        String.format(Locale.ROOT, "highJump dY=%.3f max=%.3f", st.deltaY, maxJumpY));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.FLYB, 0.25);
        }
    }

    // -------------------------------------------------------------------------
    // SpeedA: Horizontal Speed Limit (Attribute + Potion + Ice + SoulSpeed + Velocity Aware)
    // -------------------------------------------------------------------------
    private void checkSpeedA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, Location to, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.SPEEDA)) return;
        if (st.deltaXZ < 0.28) {
            st.decayBuffer(CheckType.SPEEDA, 0.2);
            return;
        }
        if (inLiqClimb || st.slimeTicks > 0) return;

        double maxSpeed = computeMaxHorizontalSpeed(p, st, to) * pingFactor;
        if (exemptions.hasActiveVelocity(st)) {
            maxSpeed += Math.max(0.45, st.grantedVelHoriz * 1.35);
        }

        if (st.deltaXZ > maxSpeed) {
            double excess = st.deltaXZ - maxSpeed;
            double buf = st.incBuffer(CheckType.SPEEDA, excess > 0.30 ? 1.5 : 1.0);
            if (buf >= 3.5) {
                var res = violations.flag(p, st, CheckType.SPEEDA, excess > 0.35 ? 1.5 : 1.0,
                        String.format(Locale.ROOT, "xz=%.3f max=%.3f", st.deltaXZ, maxSpeed));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.SPEEDA, 0.30);
        }
    }

    public static double computeMaxHorizontalSpeed(Player p, PlayerPhysicsState st, Location loc) {
        double attrSpeed = 0.1;
        AttributeInstance attr = p.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (attr != null) attrSpeed = Math.max(0.1, attr.getValue());

        // Base sprint-jump ceiling in 1.20.1 (~0.62 blocks/tick on normal ground)
        double base = 0.64 * (attrSpeed / 0.1);
        int speedAmp = getPotionAmp(p, PotionEffectType.SPEED);
        if (speedAmp > 0) base *= (1.0 + 0.22 * speedAmp);

        if (st.iceTicks > 0) base *= 1.55;
        if (ExemptionManager.isNearSpecialBlock(loc, "STAIRS") || ExemptionManager.isNearSpecialBlock(loc, "SLAB")) {
            base += 0.14;
        }
        // Check Soul Speed boots
        ItemStack boots = p.getInventory().getBoots();
        if (boots != null && boots.getEnchantmentLevel(Enchantment.SOUL_SPEED) > 0
                && ExemptionManager.isNearSpecialBlock(loc, "SOUL")) {
            base *= 1.45;
        }
        // Check ceiling head-hitter sprint boost
        if (loc.getWorld() != null && !loc.getWorld().getBlockAt(
                (int) Math.floor(loc.getX()), (int) Math.floor(loc.getY() + 2.05), (int) Math.floor(loc.getZ()))
                .getType().isAir()) {
            base += 0.20;
        }
        return base + 0.08;
    }

    // -------------------------------------------------------------------------
    // JesusA: Liquid Surface Walking
    // -------------------------------------------------------------------------
    private void checkJesusA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, Location to, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.JESUSA)) return;
        if (p.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE) || p.isSwimming()) return;
        ItemStack boots = p.getInventory().getBoots();
        if (boots != null && (boots.getEnchantmentLevel(Enchantment.FROST_WALKER) > 0
                || boots.getEnchantmentLevel(Enchantment.DEPTH_STRIDER) > 0)) {
            return;
        }
        if (st.deltaXZ < 0.26 || Math.abs(st.deltaY) > 0.035) {
            st.decayBuffer(CheckType.JESUSA, 0.25);
            return;
        }

        Block below = to.getWorld().getBlockAt((int) Math.floor(to.getX()), (int) Math.floor(to.getY() - 0.15), (int) Math.floor(to.getZ()));
        Block feet = to.getWorld().getBlockAt((int) Math.floor(to.getX()), (int) Math.floor(to.getY()), (int) Math.floor(to.getZ()));
        if (below.isLiquid() && feet.getType().isAir() && !st.serverOnGround && !ExemptionManager.isNearSpecialBlock(to, "LILY")) {
            double buf = st.incBuffer(CheckType.JESUSA, 1.0);
            if (buf >= 4.0 * pingFactor) {
                var res = violations.flag(p, st, CheckType.JESUSA, 1.25,
                        String.format(Locale.ROOT, "liquidWalk xz=%.3f dY=%.4f", st.deltaXZ, st.deltaY));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.JESUSA, 0.35);
        }
    }

    // -------------------------------------------------------------------------
    // StepA: Illegal Step Height (> 0.65 blocks in 1 tick while grounded)
    // -------------------------------------------------------------------------
    private void checkStepA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, Location to) {
        if (!violations.isCheckEnabled(CheckType.STEPA)) return;
        if (exemptions.hasActiveVelocity(st) || st.slimeTicks > 0 || st.liquidTicks > 0) return;

        int jumpAmp = getPotionAmp(p, PotionEffectType.JUMP);
        double maxStep = 0.65 + (jumpAmp * 0.12);
        if (st.lastServerOnGround && st.serverOnGround && st.deltaY > maxStep && st.deltaY < 3.5
                && !ExemptionManager.isNearSpecialBlock(to, "PISTON")
                && !ExemptionManager.isNearSpecialBlock(to, "SHULKER")) {
            double buf = st.incBuffer(CheckType.STEPA, 1.0);
            if (buf >= 2.0) {
                var res = violations.flag(p, st, CheckType.STEPA, 1.5,
                        String.format(Locale.ROOT, "stepY=%.3f max=%.3f", st.deltaY, maxStep));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.STEPA, 0.25);
        }
    }

    // -------------------------------------------------------------------------
    // NoFallA: Server-side Fall Tracking vs Spoofed onGround
    // -------------------------------------------------------------------------
    private void checkNoFallA(Player p, PlayerPhysicsState st, Location to, boolean inLiqClimb) {
        if (!violations.isCheckEnabled(CheckType.NOFALLA)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.slimeTicks > 0 || st.webTicks > 0) {
            st.serverFallDistance = 0.0;
            return;
        }
        if (exemptions.hasFlightOrGlideEffects(p)) {
            st.serverFallDistance = 0.0;
            return;
        }

        // Mid-air client spoof: claiming onGround=true while 1.5+ blocks above any solid block
        @SuppressWarnings("deprecation")
        boolean clientOnGround = p.isOnGround();
        if (clientOnGround && !st.serverOnGround && st.airTicks >= 6 && st.deltaY < -0.15) {
            double buf = st.incBuffer(CheckType.NOFALLA, 1.0);
            if (buf >= 3.0) {
                violations.flag(p, st, CheckType.NOFALLA, 1.5,
                        String.format(Locale.ROOT, "spoofGround air=%d fall=%.2f", st.airTicks, st.serverFallDistance));
            }
        } else if (st.serverOnGround) {
            // Reset cleanly on landing
            st.serverFallDistance = 0.0;
            st.decayBuffer(CheckType.NOFALLA, 0.4);
        }
    }

    // -------------------------------------------------------------------------
    // PhaseA: Solid Full-Cube Block Clipping
    // -------------------------------------------------------------------------
    private void checkPhaseA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, Location from, Location to) {
        if (!violations.isCheckEnabled(CheckType.PHASEA)) return;
        if (st.deltaXZ < 0.08 && Math.abs(st.deltaY) < 0.08) return;
        if (st.deltaXZ > 4.0) return; // Teleport handled elsewhere

        Block headTo = to.getWorld().getBlockAt((int) Math.floor(to.getX()), (int) Math.floor(to.getY() + 1.1), (int) Math.floor(to.getZ()));
        Block headFrom = from.getWorld().getBlockAt((int) Math.floor(from.getX()), (int) Math.floor(from.getY() + 1.1), (int) Math.floor(from.getZ()));

        if (isFullSolidPhaseBlock(headTo.getType()) && !isFullSolidPhaseBlock(headFrom.getType())) {
            double buf = st.incBuffer(CheckType.PHASEA, 1.0);
            if (buf >= 2.0) {
                var res = violations.flag(p, st, CheckType.PHASEA, 2.0,
                        "clipped into " + headTo.getType().name());
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.PHASEA, 0.35);
        }
    }

    // -------------------------------------------------------------------------
    // TimerA: Sliding-Window Move Packet Rate Token Bucket
    // -------------------------------------------------------------------------
    private void checkTimerA(Player p, PlayerPhysicsState st, long now, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.TIMERA)) return;
        if (st.lastMovePacketMs > 0L) {
            long diff = now - st.lastMovePacketMs;
            // Expected ~50ms per tick. Excessively fast packets push balance positive.
            st.timerBalanceMs += (50.0 - diff);
            // Clamp negative balance so idle time can't bank infinite timer bypass
            if (st.timerBalanceMs < -400.0) st.timerBalanceMs = -400.0;

            double threshold = 320.0 * pingFactor;
            if (st.timerBalanceMs > threshold) {
                st.timerBalanceMs = 0.0;
                double buf = st.incBuffer(CheckType.TIMERA, 1.0);
                if (buf >= 2.0) {
                    violations.flag(p, st, CheckType.TIMERA, 1.25,
                            String.format(Locale.ROOT, "timerBurst thresh=%.0fms", threshold));
                }
            } else {
                st.decayBuffer(CheckType.TIMERA, 0.05);
            }
        }
        st.lastMovePacketMs = now;
    }

    // Pure math helpers (unit-tested!)
    public static double predictNextDeltaY(double lastDeltaY) {
        return (lastDeltaY - MC_GRAVITY) * MC_DRAG_Y;
    }

    public static float wrapAngleDelta(float delta) {
        float d = delta % 360.0f;
        if (d >= 180.0f) d -= 360.0f;
        if (d < -180.0f) d += 360.0f;
        return d;
    }

    private static int getPotionAmp(Player p, PotionEffectType type) {
        PotionEffect eff = p.getPotionEffect(type);
        return eff != null ? (eff.getAmplifier() + 1) : 0;
    }

    private static boolean isFullSolidPhaseBlock(Material m) {
        if (!m.isSolid() || !m.isOccluding()) return false;
        String n = m.name();
        return !n.contains("DOOR") && !n.contains("GATE") && !n.contains("PISTON")
                && !n.contains("SHULKER") && !n.contains("STAIRS") && !n.contains("SLAB")
                && !n.contains("SAND") && !n.contains("GRAVEL") && !n.contains("ANVIL");
    }
}
