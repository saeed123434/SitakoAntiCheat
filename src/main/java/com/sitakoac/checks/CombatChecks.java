package com.sitakoac.checks;

import com.sitakoac.engine.ExemptionManager;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.model.CheckType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Locale;

/**
 * 5 Statistical & Geometric Combat Checks:
 * - ReachA: 3D eye-to-AABB shortest distance with ping backtrack history buffer
 * - SilentAuraA: Look-vector angle (>58°), Multi-Aura (same-tick multi-target), & post-hit snap-back
 * - AimAssistA: Mouse GCD quantization check + robotic linear tracking + inhuman snap on hit
 * - AutoClickerA: Sustained CPS ceiling (>20 CPS) + low-variance macro interval analysis
 * - CriticalsA: Packet/mini-jump critical spoofing on flat ground
 */
public final class CombatChecks {

    private final ExemptionManager exemptions;
    private final ViolationEngine violations;

    public CombatChecks(ExemptionManager exemptions, ViolationEngine violations) {
        this.exemptions = exemptions;
        this.violations = violations;
    }

    public void handleAttack(EntityDamageByEntityEvent event, Player attacker, PlayerPhysicsState aState,
                             Entity target, PlayerPhysicsState tState) {
        // Ignore sweep attacks, projectiles, thorns, EcoEnchants/SitakoItems magic AoE damage!
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (exemptions.isGloballyBypassed(attacker, aState) || exemptions.isServerLagging()) return;

        // BadPacketsA: Self-hit
        if (target.getUniqueId().equals(attacker.getUniqueId())) {
            if (violations.isCheckEnabled(CheckType.BADPACKETSA)) {
                event.setCancelled(true);
                violations.flag(attacker, aState, CheckType.BADPACKETSA, 3.0, "Self-attack packet");
            }
            return;
        }

        double pingFactor = exemptions.pingAllowanceFactor(attacker);

        // 1. ReachA (3D eye-to-AABB with ping backtrack buffer)
        if (violations.isCheckEnabled(CheckType.REACHA) && target instanceof LivingEntity) {
            Location eye = attacker.getEyeLocation();
            double minDist = distanceToExpandedBox(eye.toVector(), target.getBoundingBox(), 0.12);

            // Check target's backtrack ring buffer for lag compensation (when attacking another player)
            if (tState != null) {
                long now = System.currentTimeMillis();
                long maxBacktrackMs = Math.min(450L, Math.max(120L, attacker.getPing() + 100L));
                for (PlayerPhysicsState.BoxSnapshot snap : tState.hitboxHistory) {
                    if (now - snap.timestampMs() <= maxBacktrackMs) {
                        double d = distanceToExpandedBox(eye.toVector(), snap.box(), 0.14);
                        if (d < minDist) minDist = d;
                    }
                }
            }

            double maxAllowedReach = 3.35 + ((pingFactor - 1.0) * 0.45);
            if (minDist > maxAllowedReach && minDist < 12.0) {
                double buf = aState.incBuffer(CheckType.REACHA, minDist > (maxAllowedReach + 0.45) ? 1.5 : 1.0);
                if (buf >= 2.5) {
                    var res = violations.flag(attacker, aState, CheckType.REACHA, 1.5,
                            String.format(Locale.ROOT, "reach=%.2f max=%.2f", minDist, maxAllowedReach));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
            } else {
                aState.decayBuffer(CheckType.REACHA, 0.35);
            }
        }

        // 2. SilentAuraA (Hitbox Look Angle + Multi-Aura + Post-Hit Snap-Back arming)
        if (violations.isCheckEnabled(CheckType.SILENTAURAA)) {
            int currentTick = Bukkit.getCurrentTick();
            // Multi-Aura: hitting 2+ distinct entities in exact same tick with ENTITY_ATTACK
            if (currentTick == aState.lastHitTick && aState.lastHitTargetUuid != null
                    && !aState.lastHitTargetUuid.equals(target.getUniqueId())) {
                aState.sameTickHitCount++;
                if (aState.sameTickHitCount >= 1 && !ExemptionManager.hasCustomPluginAbilityItem(attacker.getInventory().getItemInMainHand())) {
                    var res = violations.flag(attacker, aState, CheckType.SILENTAURAA, 2.0,
                            "MultiAura hitsInTick=" + (aState.sameTickHitCount + 1));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
            } else if (currentTick != aState.lastHitTick) {
                aState.sameTickHitCount = 0;
            }
            aState.lastHitTick = currentTick;
            aState.lastHitTargetUuid = target.getUniqueId();

            // 3D Angle Check: angle between look vector and vector to target center
            Location eye = attacker.getEyeLocation();
            Vector toTarget = target.getBoundingBox().getCenter().subtract(eye.toVector());
            double dist = toTarget.length();
            if (dist > 1.15) {
                double angleDeg = computeLookAngleDegrees(eye.getDirection(), toTarget);
                double maxAngle = 58.0 + ((pingFactor - 1.0) * 14.0);
                if (angleDeg > maxAngle) {
                    double buf = aState.incBuffer(CheckType.SILENTAURAA, angleDeg > 85.0 ? 1.5 : 1.0);
                    if (buf >= 2.0) {
                        var res = violations.flag(attacker, aState, CheckType.SILENTAURAA, 1.5,
                                String.format(Locale.ROOT, "angle=%.1f° dist=%.2f", angleDeg, dist));
                        if (res.shouldCancel()) event.setCancelled(true);
                    }
                } else {
                    aState.decayBuffer(CheckType.SILENTAURAA, 0.30);
                }
            }

            // Arm post-hit snap-back check for SilentRotation KillAura
            aState.hitYaw = attacker.getLocation().getYaw();
            aState.hitPitch = attacker.getLocation().getPitch();
            aState.pendingSnapBackCheck = true;
            aState.lastHitMs = System.currentTimeMillis();
        }

        // 3. CriticalsA (Packet / Mini-Jump Critical Spoof on flat ground)
        if (violations.isCheckEnabled(CheckType.CRITICALSA) && !attacker.isInWater() && !attacker.isClimbing()) {
            boolean nearZeroY = aState.deltaY > 0.0 && aState.deltaY < 0.065;
            @SuppressWarnings("deprecation")
            boolean spoofAir = !attacker.isOnGround() && aState.serverOnGround && aState.airTicks == 0;
            if (nearZeroY && spoofAir) {
                aState.critSpoofStreak++;
                if (aState.critSpoofStreak >= 3) {
                    var res = violations.flag(attacker, aState, CheckType.CRITICALSA, 1.5,
                            String.format(Locale.ROOT, "miniJumpCrit dY=%.4f streak=%d", aState.deltaY, aState.critSpoofStreak));
                    if (res.shouldCancel()) event.setCancelled(true);
                }
            } else {
                aState.critSpoofStreak = Math.max(0, aState.critSpoofStreak - 1);
            }
        }
    }

    /**
     * Called on PlayerMoveEvent whenever yaw/pitch changes during active combat (within 1.5s of hitting).
     * Runs AimAssistA (GCD quantization + robotic constant-speed aim) and SilentAuraA (post-hit snap-back).
     */
    public void handleCombatRotation(Player p, PlayerPhysicsState st) {
        if (exemptions.isGloballyBypassed(p, st) || exemptions.isServerLagging()) return;
        long sinceHit = System.currentTimeMillis() - st.lastHitMs;

        // Post-hit instant snap-back check (SilentAura signature: flick >=45° to hit, snap back within ~6° of pre-hit yaw!)
        if (st.pendingSnapBackCheck && sinceHit <= 150L && violations.isCheckEnabled(CheckType.SILENTAURAA)) {
            float flickToHit = Math.abs(MovementChecks.wrapAngleDelta(st.hitYaw - st.preHitYaw));
            float snapBackToPre = Math.abs(MovementChecks.wrapAngleDelta(st.lastYaw - st.preHitYaw));
            if (flickToHit >= 45.0f && snapBackToPre <= 6.5f) {
                st.pendingSnapBackCheck = false;
                double buf = st.incBuffer(CheckType.SILENTAURAA, 1.5);
                if (buf >= 2.0) {
                    violations.flag(p, st, CheckType.SILENTAURAA, 1.75,
                            String.format(Locale.ROOT, "silentSnapBack flick=%.1f° return=%.1f°", flickToHit, snapBackToPre));
                }
            }
        } else if (sinceHit > 150L) {
            st.pendingSnapBackCheck = false;
            st.preHitYaw = st.lastYaw;
            st.preHitPitch = st.lastPitch;
        }

        // AimAssistA: Only evaluate during active combat (< 1.5s since last hit) and non-trivial pitch movement
        if (!violations.isCheckEnabled(CheckType.AIMASSISTA) || sinceHit > 1500L) return;

        float absDYaw = Math.abs(st.deltaYaw);
        float absDPitch = Math.abs(st.deltaPitch);
        float absLastDPitch = Math.abs(st.lastDeltaPitch);

        // 1. Mouse GCD Quantization check: real Minecraft mice obey discrete pitch GCD >= ~0.009°
        if (absDPitch > 0.08f && absDPitch < 25.0f && absLastDPitch > 0.08f && absLastDPitch < 25.0f) {
            double gcd = computeFloatGcd(absDPitch, absLastDPitch);
            if (gcd < 0.0075 && absDYaw > 1.2f) {
                st.gcdViolations++;
                if (st.gcdViolations >= 8) {
                    st.gcdViolations = 4;
                    violations.flag(p, st, CheckType.AIMASSISTA, 1.25,
                            String.format(Locale.ROOT, "nonMouseGCD=%.5f dYaw=%.2f dPitch=%.2f", gcd, absDYaw, absDPitch));
                }
            } else {
                st.gcdViolations = Math.max(0, st.gcdViolations - 1);
            }
        }

        // 2. Constant-velocity linear lock (robotic smooth-aim: deltaYaw > 2.5° with accel < 0.005°)
        float yawAccel = Math.abs(absDYaw - Math.abs(st.lastDeltaYaw));
        if (absDYaw > 2.5f && absDYaw < 30.0f && yawAccel < 0.008f && absDPitch > 0.01f) {
            st.linearAimStreak++;
            if (st.linearAimStreak >= 6) {
                st.linearAimStreak = 2;
                violations.flag(p, st, CheckType.AIMASSISTA, 1.25,
                        String.format(Locale.ROOT, "roboticLinearAim dYaw=%.2f accel=%.4f", absDYaw, yawAccel));
            }
        } else {
            st.linearAimStreak = Math.max(0, st.linearAimStreak - 1);
        }
    }

    /**
     * AutoClickerA: Tracks arm swings (ignoring block digging!) for >20 CPS ceiling & robotic macro variance.
     */
    public void handleSwing(Player p, PlayerPhysicsState st) {
        if (!violations.isCheckEnabled(CheckType.AUTOCLICKERA)) return;
        if (exemptions.isGloballyBypassed(p, st) || exemptions.isServerLagging()) return;
        long now = System.currentTimeMillis();
        if (now - st.lastDigActionMs < 350L) return; // Don't flag mining/digging!

        st.clickTimesMs.addLast(now);
        while (st.clickTimesMs.size() > 30) st.clickTimesMs.removeFirst();

        // Count clicks in last 1000ms
        int cps = 0;
        for (long t : st.clickTimesMs) {
            if (now - t <= 1000L) cps++;
        }

        if (cps > 21) {
            double buf = st.incBuffer(CheckType.AUTOCLICKERA, 1.0);
            if (buf >= 2.0) {
                violations.flag(p, st, CheckType.AUTOCLICKERA, 1.5, "highCPS=" + cps);
            }
            return;
        }

        // Statistical std-dev check on last 24 click intervals (macros have near-zero variance!)
        if (st.clickTimesMs.size() >= 24 && cps >= 10) {
            double stdDev = computeClickIntervalStdDev(st.clickTimesMs);
            if (stdDev >= 0.0 && stdDev < 3.5) {
                st.clickTimesMs.clear();
                violations.flag(p, st, CheckType.AUTOCLICKERA, 1.5,
                        String.format(Locale.ROOT, "macroConsistency cps=%d stdDev=%.2fms", cps, stdDev));
            }
        } else {
            st.decayBuffer(CheckType.AUTOCLICKERA, 0.15);
        }
    }

    // -------------------------------------------------------------------------
    // Pure Math Helpers (Unit-Tested!)
    // -------------------------------------------------------------------------

    public static double distanceToExpandedBox(Vector point, BoundingBox box, double expand) {
        double minX = box.getMinX() - expand, maxX = box.getMaxX() + expand;
        double minY = box.getMinY() - expand, maxY = box.getMaxY() + expand;
        double minZ = box.getMinZ() - expand, maxZ = box.getMaxZ() + expand;

        double cx = Math.max(minX, Math.min(point.getX(), maxX));
        double cy = Math.max(minY, Math.min(point.getY(), maxY));
        double cz = Math.max(minZ, Math.min(point.getZ(), maxZ));

        double dx = point.getX() - cx;
        double dy = point.getY() - cy;
        double dz = point.getZ() - cz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public static double computeLookAngleDegrees(Vector lookDir, Vector toTarget) {
        if (lookDir.lengthSquared() == 0 || toTarget.lengthSquared() == 0) return 0.0;
        Vector a = lookDir.clone().normalize();
        Vector b = toTarget.clone().normalize();
        double dot = Math.max(-1.0, Math.min(1.0, a.dot(b)));
        return Math.toDegrees(Math.acos(dot));
    }

    public static double computeFloatGcd(double a, double b) {
        double x = Math.abs(a);
        double y = Math.abs(b);
        int iter = 0;
        while (y > 1e-4 && iter++ < 40) {
            double r = x % y;
            x = y;
            y = r;
        }
        return x;
    }

    public static double computeClickIntervalStdDev(Iterable<Long> timestamps) {
        double[] intervals = new double[32];
        int count = 0;
        long prev = -1L;
        for (long t : timestamps) {
            if (prev >= 0L) {
                long dt = t - prev;
                if (dt > 5L && dt < 250L && count < intervals.length) {
                    intervals[count++] = dt;
                }
            }
            prev = t;
        }
        if (count < 15) return -1.0;
        double mean = 0.0;
        for (int i = 0; i < count; i++) mean += intervals[i];
        mean /= count;
        double var = 0.0;
        for (int i = 0; i < count; i++) {
            double d = intervals[i] - mean;
            var += d * d;
        }
        return Math.sqrt(var / count);
    }
}
