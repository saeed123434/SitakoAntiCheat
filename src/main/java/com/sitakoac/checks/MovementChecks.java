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
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.Locale;

/**
 * 12 Physics-Predicted Movement Checks (FlyA, FlyB, FlyC, SpeedA, ElytraA, BoatFlyA,
 * JesusA, StepA, NoFallA, PhaseA, TimerA, InvMoveA) calibrated for Paper 1.20.1 Survival.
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

        // Update rotation deltas ALWAYS (needed by CombatChecks AimAssist/SilentAura)
        st.lastDeltaYaw = st.deltaYaw;
        st.lastDeltaPitch = st.deltaPitch;
        if (st.hasPreviousMove) {
            st.deltaYaw = wrapAngleDelta(to.getYaw() - st.lastYaw);
            st.deltaPitch = to.getPitch() - st.lastPitch;
        }
        st.lastYaw = to.getYaw();
        st.lastPitch = to.getPitch();
        st.hasPreviousMove = true;

        // Record hitbox snapshot for ping-compensated ReachA
        st.recordHitbox(p.getBoundingBox());

        // CRITICAL FIX: Ignore rotation-only moves for position/gravity/airTicks math so turning head in mid-air
        // never injects deltaY=0.0 into gravity prediction!
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
            return;
        }

        st.lastDeltaX = st.deltaX;
        st.lastDeltaY = st.deltaY;
        st.lastDeltaZ = st.deltaZ;
        st.lastDeltaXZ = st.deltaXZ;

        st.deltaX = dx;
        st.deltaY = dy;
        st.deltaZ = dz;
        st.deltaXZ = Math.hypot(dx, dz);

        // Update server-side ground & environment counters
        st.lastServerOnGround = st.serverOnGround;
        st.serverOnGround = ExemptionManager.isServerOnGround(to);
        boolean inLiquidOrClimb = ExemptionManager.isInLiquidOrClimbable(p, to);

        if (inLiquidOrClimb) {
            st.liquidTicks = Math.min(40, st.liquidTicks + 2);
            st.climbTicks = p.isClimbing() ? Math.min(40, st.climbTicks + 2) : Math.max(0, st.climbTicks - 1);
            st.airTicks = 0;
            st.airAscentTicks = 0;
            st.zeroFallAirTicks = 0;
            st.serverFallDistance = 0.0;
            st.spoofedNoFallThisFall = false;
        } else {
            st.liquidTicks = Math.max(0, st.liquidTicks - 1);
            st.climbTicks = Math.max(0, st.climbTicks - 1);
            if (st.serverOnGround) {
                // Apply real missing fall damage if player landed after spoofing NoFall
                if (st.spoofedNoFallThisFall && st.serverFallDistance > 3.5 && !exemptions.isMovementExempt(p, st)
                        && violations.isEnforcementEnabled() && violations.getCheckConfig(CheckType.NOFALLA).setback) {
                    double realDamage = Math.min(20.0, st.serverFallDistance - 3.0);
                    if (realDamage >= 1.0 && p.getFallDistance() < 1.0f) {
                        p.damage(realDamage);
                    }
                }
                st.groundTicks++;
                st.airTicks = 0;
                st.airAscentTicks = 0;
                st.zeroFallAirTicks = 0;
                st.serverFallDistance = 0.0;
                st.spoofedNoFallThisFall = false;
                if (st.groundTicks >= 2 && System.currentTimeMillis() > st.setbackLockUntilMs) {
                    st.lastSafeGround = to.clone();
                }
            } else {
                if (st.airTicks == 0) {
                    st.airStartY = from.getY();
                    st.peakAirY = to.getY();
                } else if (to.getY() > st.peakAirY) {
                    st.peakAirY = to.getY();
                }
                st.airTicks++;
                st.groundTicks = 0;
                if (st.deltaY > 0.02) {
                    st.airAscentTicks++;
                } else {
                    st.airAscentTicks = 0;
                }
                if (to.getY() >= st.peakAirY - 0.25) {
                    st.zeroFallAirTicks++;
                } else {
                    st.zeroFallAirTicks = 0;
                }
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
            if (st.deltaY > 0.08 || st.deltaXZ > 0.32) {
                Location anchor = st.setbackAnchor.clone();
                anchor.setYaw(to.getYaw());
                anchor.setPitch(to.getPitch());
                event.setTo(anchor);
                return;
            }
        }

        // FlyC Ability Spoof check runs BEFORE movement exemption if client claims isFlying without allowFlight!
        if (violations.isCheckEnabled(CheckType.FLYC) && !exemptions.isGloballyBypassed(p, st)
                && p.isFlying() && !p.getAllowFlight()) {
            p.setFlying(false);
            var res = violations.flag(p, st, CheckType.FLYC, 3.5, "illegalFlyingAbility allowFlight=false");
            if (res.shouldCancel()) event.setCancelled(true);
            return;
        }

        if (exemptions.isMovementExempt(p, st) || exemptions.isServerLagging()) {
            st.serverFallDistance = 0.0;
            st.elytraTicks = 0;
            return;
        }

        double pingFactor = exemptions.pingAllowanceFactor(p);

        // ElytraA handles gliding separately from ground/air Fly checks
        if (p.isGliding()) {
            st.elytraTicks++;
            checkElytraA(event, p, st, now, pingFactor);
            checkTimerA(p, st, now, pingFactor);
            checkPhaseA(event, p, st, from, to);
            return;
        } else {
            st.elytraTicks = 0;
        }

        checkTimerA(p, st, now, pingFactor);
        checkFlyA(event, p, st, inLiquidOrClimb, pingFactor);
        checkFlyB(event, p, st, inLiquidOrClimb, pingFactor);
        checkFlyC(event, p, st, inLiquidOrClimb, pingFactor);
        checkSpeedA(event, p, st, to, inLiquidOrClimb, pingFactor);
        checkJesusA(event, p, st, to, pingFactor);
        checkStepA(event, p, st, to);
        checkNoFallA(p, st, inLiquidOrClimb);
        checkPhaseA(event, p, st, from, to);
        checkInvMoveA(event, p, st, now, inLiquidOrClimb);
    }

    // -------------------------------------------------------------------------
    // FlyA: Full Gravity Prediction (Hover, Glide, SlowFall-Spoof & Steady Upward Fly)
    // -------------------------------------------------------------------------
    private void checkFlyA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.FLYA)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.climbTicks > 0 || st.webTicks > 0 || st.slimeTicks > 0) return;
        if (exemptions.hasFlightOrGlideEffects(p) || exemptions.hasActiveVelocity(st) || ExemptionManager.isWearingCustomFlightArmor(p)) return;

        // Ignore ceiling head-bonk ticks where hitting a block above caps deltaY to 0
        if (isNearCeiling(event.getTo())) {
            st.decayBuffer(CheckType.FLYA, 0.25);
            return;
        }

        double defiance = computeGravityDefiance(st.deltaY, st.lastDeltaY, st.airTicks, pingFactor);
        if (defiance > 0.0) {
            double bufGain = defiance > 0.16 ? 1.5 : 1.0;
            double buf = st.incBuffer(CheckType.FLYA, bufGain);
            if (buf >= 2.0) {
                double vlGain = defiance > 0.20 ? 2.0 : 1.5;
                var res = violations.flag(p, st, CheckType.FLYA, vlGain,
                        String.format(Locale.ROOT, "dY=%.3f pred=%.3f diff=+%.3f air=%d",
                                st.deltaY, predictNextDeltaY(st.lastDeltaY), defiance, st.airTicks));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.FLYA, 0.40);
        }
    }

    /**
     * Pure deterministic gravity defiance score (0.0 if legit vanilla arc, positive excess if defying gravity).
     * Fixes the old Math.abs(dY) < 0.12 blindspot so hover, glide, AND steady upward flight ALL return > 0!
     */
    public static double computeGravityDefiance(double deltaY, double lastDeltaY, int airTicks, double pingFactor) {
        if (airTicks < 5) return 0.0;
        double predicted = predictNextDeltaY(lastDeltaY);
        double diff = deltaY - predicted; // positive => falling slower than gravity, hovering, or climbing!
        // Note: pure hover (dY=0 -> pred=-0.0784) has diff=+0.0784; glide (dY=-0.05) has diff=+0.0774.
        // Vanilla arcs have |diff| < 0.005, so 0.035..0.0525 safely separates legit arcs from hover/glide/climb!
        double clampedPing = Math.min(1.5, Math.max(1.0, pingFactor));
        double tolerance = 0.035 * clampedPing;
        if (diff > tolerance && deltaY > -0.45) {
            return diff;
        }
        // Slow-glide cheat falling at steady -0.05..-0.35 while terminal velocity keeps accelerating downward
        if (airTicks >= 9 && diff > (0.045 * clampedPing) && deltaY > -0.35) {
            return diff;
        }
        return 0.0;
    }

    // -------------------------------------------------------------------------
    // FlyB: Mid-Air Ascent, Sustained Upward Climb, AirJump & HighJump
    // -------------------------------------------------------------------------
    private void checkFlyB(PlayerMoveEvent event, Player p, PlayerPhysicsState st, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.FLYB)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.climbTicks > 0 || st.slimeTicks > 0) return;
        if (exemptions.hasFlightOrGlideEffects(p) || exemptions.hasActiveVelocity(st) || ExemptionManager.isWearingCustomFlightArmor(p)) return;

        int jumpAmp = getPotionAmp(p, PotionEffectType.JUMP);
        double maxJumpY = 0.42 + (jumpAmp * 0.115) + 0.12;
        int maxLegitAscentTicks = 6 + (jumpAmp * 2); // Normal vanilla jump ascends for exactly 5-6 ticks!

        String reason = evaluateFlyAscent(st.deltaY, st.lastDeltaY, st.airTicks, st.airAscentTicks, maxJumpY, maxLegitAscentTicks, pingFactor);
        if (reason != null && !ExemptionManager.isNearSpecialBlock(event.getTo(), "STAIRS")
                && !ExemptionManager.isNearSpecialBlock(event.getTo(), "PISTON")) {
            double buf = st.incBuffer(CheckType.FLYB, 1.0);
            if (buf >= 1.5) {
                var res = violations.flag(p, st, CheckType.FLYB, 2.0, reason);
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.FLYB, 0.30);
        }
    }

    /**
     * Pure deterministic ascent evaluator covering:
     * (1) Mid-air upward acceleration / AirJump,
     * (2) Sustained constant-speed upward flight (e.g. +0.25, +0.25, +0.25...),
     * (3) Illegal single-tick HighJump.
     */
    public static String evaluateFlyAscent(
            double deltaY, double lastDeltaY, int airTicks, int airAscentTicks,
            double maxJumpY, int maxLegitAscentTicks, double pingFactor
    ) {
        if (airTicks >= 4 && deltaY > 0.05 && deltaY > (lastDeltaY + 0.035)) {
            return String.format(Locale.ROOT, "midAirAscent dY=%.3f last=%.3f air=%d", deltaY, lastDeltaY, airTicks);
        }
        if (airAscentTicks > maxLegitAscentTicks && deltaY > 0.02) {
            return String.format(Locale.ROOT, "sustainedClimb dY=%.3f ascentTicks=%d air=%d", deltaY, airAscentTicks, airTicks);
        }
        if (deltaY > maxJumpY * pingFactor && deltaY < 5.0) {
            return String.format(Locale.ROOT, "highJump dY=%.3f max=%.3f", deltaY, maxJumpY);
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // FlyC: Mid-Air GroundSpoof & Sustained Zero-Fall Air Time
    // -------------------------------------------------------------------------
    private void checkFlyC(PlayerMoveEvent event, Player p, PlayerPhysicsState st, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.FLYC)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.climbTicks > 0 || st.webTicks > 0 || st.slimeTicks > 0) return;
        if (exemptions.hasFlightOrGlideEffects(p) || exemptions.hasActiveVelocity(st) || ExemptionManager.isWearingCustomFlightArmor(p)) return;

        @SuppressWarnings("deprecation")
        boolean clientOnGround = p.isOnGround();

        // 1. Mid-air client onGround spoof while hovering or ascending (not covered by NoFallA)
        if (clientOnGround && !st.serverOnGround && st.airTicks >= 4 && st.deltaY >= -0.05) {
            double buf = st.incBuffer(CheckType.FLYC, 1.0);
            if (buf >= 2.0) {
                var res = violations.flag(p, st, CheckType.FLYC, 2.0,
                        String.format(Locale.ROOT, "airGroundSpoof dY=%.3f air=%d", st.deltaY, st.airTicks));
                if (res.shouldCancel()) event.setCancelled(true);
            }
            return;
        }

        // 2. Sustained airborne time without descending below peak (catches subtle 0.0/-0.01 alternating fly!)
        int maxZeroFallTicks = (int) Math.round(14 * pingFactor);
        if (st.zeroFallAirTicks >= maxZeroFallTicks && !isNearCeiling(event.getTo())) {
            var res = violations.flag(p, st, CheckType.FLYC, 2.0,
                    String.format(Locale.ROOT, "zeroFallHover ticks=%d air=%d", st.zeroFallAirTicks, st.airTicks));
            st.zeroFallAirTicks = Math.max(0, maxZeroFallTicks - 4);
            if (res.shouldCancel()) event.setCancelled(true);
        } else {
            st.decayBuffer(CheckType.FLYC, 0.30);
        }
    }

    // -------------------------------------------------------------------------
    // SpeedA: Horizontal Speed Limit + Mid-Air Strafe Friction Check
    // -------------------------------------------------------------------------
    private void checkSpeedA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, Location to, boolean inLiqClimb, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.SPEEDA)) return;
        if (st.deltaXZ < 0.27) {
            st.decayBuffer(CheckType.SPEEDA, 0.25);
            return;
        }
        if (inLiqClimb || st.slimeTicks > 0) return;

        double maxSpeed = computeMaxHorizontalSpeed(p, st, to) * pingFactor;
        if (exemptions.hasActiveVelocity(st)) {
            maxSpeed += Math.max(0.45, st.grantedVelHoriz * 1.35);
        }

        if (st.deltaXZ > maxSpeed) {
            double excess = st.deltaXZ - maxSpeed;
            double buf = st.incBuffer(CheckType.SPEEDA, excess > 0.28 ? 1.5 : 1.0);
            if (buf >= 3.0) {
                var res = violations.flag(p, st, CheckType.SPEEDA, excess > 0.32 ? 1.75 : 1.25,
                        String.format(Locale.ROOT, "xz=%.3f max=%.3f", st.deltaXZ, maxSpeed));
                if (res.shouldCancel()) event.setCancelled(true);
            }
            return;
        }

        // Mid-air AirStrafe / Bhop friction check: in air (airTicks >= 3), horizontal speed decays by ~0.91 + 0.026
        if (st.airTicks >= 3 && !exemptions.hasActiveVelocity(st) && st.iceTicks == 0 && st.lastDeltaXZ > 0.22) {
            double expectedAirMax = (st.lastDeltaXZ * 0.91 + 0.035) * pingFactor;
            int speedAmp = getPotionAmp(p, PotionEffectType.SPEED);
            if (speedAmp > 0) expectedAirMax *= (1.0 + 0.15 * speedAmp);
            if (st.deltaXZ > expectedAirMax + 0.06) {
                double buf = st.incBuffer(CheckType.SPEEDA, 1.0);
                if (buf >= 3.5) {
                    var res = violations.flag(p, st, CheckType.SPEEDA, 1.25,
                            String.format(Locale.ROOT, "airFriction xz=%.3f pred=%.3f air=%d", st.deltaXZ, expectedAirMax, st.airTicks));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
                return;
            }
        }
        st.decayBuffer(CheckType.SPEEDA, 0.30);
    }

    public static double computeMaxHorizontalSpeed(Player p, PlayerPhysicsState st, Location loc) {
        double attrSpeed = 0.1;
        AttributeInstance attr = p.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (attr != null) attrSpeed = Math.max(0.1, attr.getValue());

        double base = 0.63 * (attrSpeed / 0.1);
        int speedAmp = getPotionAmp(p, PotionEffectType.SPEED);
        if (speedAmp > 0) base *= (1.0 + 0.22 * speedAmp);

        if (st.iceTicks > 0) base *= 1.55;
        if (ExemptionManager.isNearSpecialBlock(loc, "STAIRS") || ExemptionManager.isNearSpecialBlock(loc, "SLAB")) {
            base += 0.14;
        }
        ItemStack boots = p.getInventory().getBoots();
        if (boots != null && boots.getEnchantmentLevel(Enchantment.SOUL_SPEED) > 0
                && ExemptionManager.isNearSpecialBlock(loc, "SOUL")) {
            base *= 1.45;
        }
        if (loc.getWorld() != null && !loc.getWorld().getBlockAt(
                (int) Math.floor(loc.getX()), (int) Math.floor(loc.getY() + 2.05), (int) Math.floor(loc.getZ()))
                .isPassable()) {
            base += 0.20;
        }
        return base + 0.07;
    }

    // -------------------------------------------------------------------------
    // ElytraA: ElytraFly (Constant Altitude / Climbing Without Fireworks / Impossible Speed)
    // -------------------------------------------------------------------------
    private void checkElytraA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, long now, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.ELYTRAA)) return;
        if (now < st.fireworkBoostUntilMs || st.elytraTicks < 6 || exemptions.hasActiveVelocity(st)) {
            st.decayBuffer(CheckType.ELYTRAA, 0.3);
            return;
        }

        // 1. Impossible horizontal Elytra speed without rocket (> 2.4 blocks/tick)
        if (st.deltaXZ > 2.35 * pingFactor) {
            double buf = st.incBuffer(CheckType.ELYTRAA, 1.5);
            if (buf >= 2.5) {
                var res = violations.flag(p, st, CheckType.ELYTRAA, 1.75,
                        String.format(Locale.ROOT, "elytraSpeed xz=%.3f", st.deltaXZ));
                if (res.shouldCancel()) event.setCancelled(true);
            }
            return;
        }

        // 2. Flat/ascending ElytraFly while looking level/down (no pitch swoop lift!)
        float pitch = p.getLocation().getPitch();
        if (st.deltaY >= -0.01 && Math.abs(st.deltaY - st.lastDeltaY) < 0.025 && pitch > -8.0f && st.deltaXZ > 0.35) {
            double buf = st.incBuffer(CheckType.ELYTRAA, 1.0);
            if (buf >= 4.0) {
                var res = violations.flag(p, st, CheckType.ELYTRAA, 1.75,
                        String.format(Locale.ROOT, "elytraHover dY=%.3f xz=%.3f pitch=%.1f", st.deltaY, st.deltaXZ, pitch));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.ELYTRAA, 0.25);
        }
    }

    // -------------------------------------------------------------------------
    // BoatFlyA: Vehicle Hover, BoatFly Ascent & Illegal Vehicle Speed
    // -------------------------------------------------------------------------
    public void handleVehicleMove(VehicleMoveEvent event, Player driver, PlayerPhysicsState st) {
        if (!violations.isCheckEnabled(CheckType.BOATFLYA)) return;
        if (exemptions.isGloballyBypassed(driver, st) || exemptions.isServerLagging()) return;

        Vehicle vehicle = event.getVehicle();
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to.getWorld() == null || !to.getWorld().equals(from.getWorld())) return;

        double dy = to.getY() - from.getY();
        double dxz = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
        boolean onSolidOrLiquid = ExemptionManager.isServerOnGround(to)
                || to.getWorld().getBlockAt(to.getBlockX(), to.getBlockY(), to.getBlockZ()).isLiquid()
                || to.getWorld().getBlockAt(to.getBlockX(), to.getBlockY() - 1, to.getBlockZ()).isLiquid();

        if (vehicle instanceof Boat) {
            if (!onSolidOrLiquid) {
                st.vehicleAirTicks++;
                if (st.vehicleAirTicks >= 5 && dy >= -0.02) {
                    double buf = st.incBuffer(CheckType.BOATFLYA, 1.0);
                    if (buf >= 2.0) {
                        var res = violations.flag(driver, st, CheckType.BOATFLYA, 2.0,
                                String.format(Locale.ROOT, "boatFly dY=%.3f air=%d", dy, st.vehicleAirTicks));
                        if (res.shouldCancel()) {
                            vehicle.teleport(from);
                            vehicle.setVelocity(new Vector(0, -0.3, 0));
                        }
                    }
                    return;
                }
            } else {
                st.vehicleAirTicks = 0;
            }
            // Boat speed cap (allow ice boat speed up to 2.2/tick!)
            double maxBoatSpeed = ExemptionManager.isNearSpecialBlock(to, "ICE") ? 2.25 : 0.72;
            if (dxz > maxBoatSpeed * exemptions.pingAllowanceFactor(driver)) {
                double buf = st.incBuffer(CheckType.BOATFLYA, 1.0);
                if (buf >= 3.0) {
                    var res = violations.flag(driver, st, CheckType.BOATFLYA, 1.5,
                            String.format(Locale.ROOT, "boatSpeed xz=%.3f max=%.2f", dxz, maxBoatSpeed));
                    if (res.shouldCancel()) vehicle.teleport(from);
                }
                return;
            }
        }
        st.decayBuffer(CheckType.BOATFLYA, 0.30);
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
        if (st.deltaXZ < 0.24 || Math.abs(st.deltaY) > 0.04) {
            st.decayBuffer(CheckType.JESUSA, 0.25);
            return;
        }

        Block below = to.getWorld().getBlockAt((int) Math.floor(to.getX()), (int) Math.floor(to.getY() - 0.15), (int) Math.floor(to.getZ()));
        Block feet = to.getWorld().getBlockAt((int) Math.floor(to.getX()), (int) Math.floor(to.getY()), (int) Math.floor(to.getZ()));
        if (below.isLiquid() && feet.isPassable() && !feet.isLiquid() && !st.serverOnGround
                && !ExemptionManager.isNearSpecialBlock(to, "LILY")) {
            double buf = st.incBuffer(CheckType.JESUSA, 1.0);
            if (buf >= 3.0 * pingFactor) {
                var res = violations.flag(p, st, CheckType.JESUSA, 1.5,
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
            if (buf >= 1.5) {
                var res = violations.flag(p, st, CheckType.STEPA, 1.75,
                        String.format(Locale.ROOT, "stepY=%.3f max=%.3f", st.deltaY, maxStep));
                if (res.shouldCancel()) event.setCancelled(true);
            }
        } else {
            st.decayBuffer(CheckType.STEPA, 0.25);
        }
    }

    // -------------------------------------------------------------------------
    // NoFallA: Server-side Fall Tracking vs Spoofed onGround + Real Damage
    // -------------------------------------------------------------------------
    private void checkNoFallA(Player p, PlayerPhysicsState st, boolean inLiqClimb) {
        if (!violations.isCheckEnabled(CheckType.NOFALLA)) return;
        if (inLiqClimb || st.liquidTicks > 0 || st.slimeTicks > 0 || st.webTicks > 0) {
            st.serverFallDistance = 0.0;
            st.spoofedNoFallThisFall = false;
            return;
        }
        if (exemptions.hasFlightOrGlideEffects(p)) {
            st.serverFallDistance = 0.0;
            st.spoofedNoFallThisFall = false;
            return;
        }

        @SuppressWarnings("deprecation")
        boolean clientOnGround = p.isOnGround();
        if (clientOnGround && !st.serverOnGround && st.airTicks >= 5 && st.deltaY < -0.12) {
            st.spoofedNoFallThisFall = true;
            double buf = st.incBuffer(CheckType.NOFALLA, 1.0);
            if (buf >= 2.5) {
                violations.flag(p, st, CheckType.NOFALLA, 1.75,
                        String.format(Locale.ROOT, "spoofGround air=%d fall=%.2f", st.airTicks, st.serverFallDistance));
            }
        } else if (st.serverOnGround) {
            st.decayBuffer(CheckType.NOFALLA, 0.4);
        }
    }

    // -------------------------------------------------------------------------
    // PhaseA: Ray-Marched Solid Full-Cube Block Clipping & VClip
    // -------------------------------------------------------------------------
    private void checkPhaseA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, Location from, Location to) {
        if (!violations.isCheckEnabled(CheckType.PHASEA)) return;
        double dist3d = Math.sqrt(st.deltaX * st.deltaX + st.deltaY * st.deltaY + st.deltaZ * st.deltaZ);
        if (dist3d < 0.08 || dist3d > 6.0) return;

        int steps = Math.min(12, Math.max(2, (int) Math.ceil(dist3d / 0.35)));
        Block fromHead = from.getWorld().getBlockAt((int) Math.floor(from.getX()), (int) Math.floor(from.getY() + 1.1), (int) Math.floor(from.getZ()));
        if (isFullSolidPhaseBlock(fromHead.getType())) return; // Already stuck inside a block

        for (int i = 1; i <= steps; i++) {
            double frac = (double) i / steps;
            double sx = from.getX() + st.deltaX * frac;
            double sy = from.getY() + st.deltaY * frac + 1.1;
            double sz = from.getZ() + st.deltaZ * frac;
            Block sample = to.getWorld().getBlockAt((int) Math.floor(sx), (int) Math.floor(sy), (int) Math.floor(sz));
            if (isFullSolidPhaseBlock(sample.getType())) {
                double buf = st.incBuffer(CheckType.PHASEA, Math.abs(st.deltaY) > 1.5 ? 2.0 : 1.0);
                if (buf >= 1.5) {
                    String kind = Math.abs(st.deltaY) > 1.5 ? "VClip " : "Phase ";
                    var res = violations.flag(p, st, CheckType.PHASEA, 2.5,
                            kind + "through " + sample.getType().name());
                    if (res.shouldCancel()) event.setCancelled(true);
                }
                return;
            }
        }
        st.decayBuffer(CheckType.PHASEA, 0.35);
    }

    // -------------------------------------------------------------------------
    // TimerA: Sliding-Window Move Packet Rate + Blink Burst
    // -------------------------------------------------------------------------
    private void checkTimerA(Player p, PlayerPhysicsState st, long now, double pingFactor) {
        if (!violations.isCheckEnabled(CheckType.TIMERA)) return;
        if (st.lastMovePacketMs > 0L) {
            long diff = now - st.lastMovePacketMs;

            // Blink check: huge horizontal/vertical jump immediately after > 700ms silence without teleport/velocity
            if (diff > 700L && (st.deltaXZ > 2.2 || Math.abs(st.deltaY) > 2.0) && !exemptions.hasActiveVelocity(st)) {
                double buf = st.incBuffer(CheckType.TIMERA, 1.5);
                if (buf >= 2.0) {
                    violations.flag(p, st, CheckType.TIMERA, 1.75,
                            String.format(Locale.ROOT, "blinkGap=%dms xz=%.2f dY=%.2f", diff, st.deltaXZ, st.deltaY));
                }
                st.lastMovePacketMs = now;
                return;
            }

            st.timerBalanceMs += (50.0 - diff);
            if (st.timerBalanceMs < -350.0) st.timerBalanceMs = -350.0;

            double threshold = 260.0 * pingFactor;
            if (st.timerBalanceMs > threshold) {
                st.timerBalanceMs = 0.0;
                double buf = st.incBuffer(CheckType.TIMERA, 1.0);
                if (buf >= 2.0) {
                    violations.flag(p, st, CheckType.TIMERA, 1.5,
                            String.format(Locale.ROOT, "timerBurst thresh=%.0fms", threshold));
                }
            } else {
                st.decayBuffer(CheckType.TIMERA, 0.08);
            }
        }
        st.lastMovePacketMs = now;
    }

    // -------------------------------------------------------------------------
    // InvMoveA: Moving / Sprinting While an Inventory GUI is Open
    // -------------------------------------------------------------------------
    private void checkInvMoveA(PlayerMoveEvent event, Player p, PlayerPhysicsState st, long now, boolean inLiqClimb) {
        if (!violations.isCheckEnabled(CheckType.INVMOVEA)) return;
        if (!st.inventoryOpen || inLiqClimb || exemptions.hasActiveVelocity(st) || st.iceTicks > 0) {
            st.invMoveTicks = 0;
            return;
        }
        // Allow 450ms natural momentum glide right after opening a GUI
        if (now - st.inventoryOpenSinceMs < 450L) return;

        if (st.deltaXZ > 0.16 || p.isSprinting() || st.deltaY > 0.25) {
            st.invMoveTicks++;
            if (st.invMoveTicks >= 5) {
                st.invMoveTicks = 2;
                var res = violations.flag(p, st, CheckType.INVMOVEA, 1.75,
                        String.format(Locale.ROOT, "invMove xz=%.3f sprint=%s", st.deltaXZ, p.isSprinting()));
                if (res.shouldCancel()) {
                    event.setCancelled(true);
                    p.closeInventory();
                }
            }
        } else {
            st.invMoveTicks = Math.max(0, st.invMoveTicks - 1);
        }
    }

    // -------------------------------------------------------------------------
    // Pure Physics Helpers (Unit-Tested!)
    // -------------------------------------------------------------------------

    public static double predictNextDeltaY(double lastDeltaY) {
        return (lastDeltaY - MC_GRAVITY) * MC_DRAG_Y;
    }

    public static float wrapAngleDelta(float delta) {
        float d = delta % 360.0f;
        if (d >= 180.0f) d -= 360.0f;
        if (d < -180.0f) d += 360.0f;
        return d;
    }

    public static int getPotionAmp(Player p, PotionEffectType type) {
        PotionEffect eff = p.getPotionEffect(type);
        return eff != null ? (eff.getAmplifier() + 1) : 0;
    }

    private static boolean isNearCeiling(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        Block head = loc.getWorld().getBlockAt(
                (int) Math.floor(loc.getX()),
                (int) Math.floor(loc.getY() + 1.95),
                (int) Math.floor(loc.getZ())
        );
        return !head.isPassable();
    }

    private static boolean isFullSolidPhaseBlock(Material m) {
        if (!m.isSolid() || !m.isOccluding()) return false;
        String n = m.name();
        return !n.contains("DOOR") && !n.contains("GATE") && !n.contains("SLAB")
                && !n.contains("STAIRS") && !n.contains("PISTON") && !n.contains("SHULKER")
                && !n.contains("GLASS") && !n.contains("FENCE") && !n.contains("SIGN")
                && !n.contains("SCAFFOLD");
    }
}
