package com.sitakoac.engine;

import com.sitakoac.model.CheckType;
import org.bukkit.Location;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player physics, combat, rotation, click, digging, placement, velocity, backtrack, and VL state.
 */
public final class PlayerPhysicsState {

    public record BoxSnapshot(long timestampMs, BoundingBox box) {}

    private final UUID uuid;

    // Movement & physics
    public double deltaX, deltaY, deltaZ, deltaXZ;
    public double lastDeltaX, lastDeltaY, lastDeltaZ, lastDeltaXZ;
    public float lastYaw, lastPitch;
    public float deltaYaw, deltaPitch, lastDeltaYaw, lastDeltaPitch;
    public boolean hasPreviousMove;

    public boolean serverOnGround;
    public boolean lastServerOnGround;
    public int airTicks;
    public int groundTicks;
    public int iceTicks;
    public int slimeTicks;
    public int liquidTicks;
    public int climbTicks;
    public int webTicks;
    public int airAscentTicks;
    public int zeroFallAirTicks;
    public double airStartY;
    public double peakAirY;
    public double serverFallDistance;
    public boolean spoofedNoFallThisFall;
    public Location lastSafeGround;

    // Elytra & Vehicle state
    public long fireworkBoostUntilMs;
    public int elytraTicks;
    public int vehicleAirTicks;
    public double lastVehicleY;
    public boolean hasLastVehicleY;

    // InventoryMove & NoSlow state
    public boolean inventoryOpen;
    public long inventoryOpenSinceMs;
    public int invMoveTicks;
    public long itemUseStartMs;
    public int noSlowTicks;

    // Grace windows (epoch ms)
    public long joinTimeMs = System.currentTimeMillis();
    public long teleportGraceUntilMs;
    public long flightGraceUntilMs;
    public long glideGraceUntilMs;
    public long velocityGraceUntilMs;
    public double grantedVelHoriz;
    public double grantedVelVert;
    public long damageGraceUntilMs;
    public long pistonGraceUntilMs;
    public long setbackLockUntilMs;
    public Location setbackAnchor;

    // Velocity (Anti-Knockback) verification
    public boolean pendingVelocityCheck;
    public double pendingVelHoriz;
    public double pendingVelVert;
    public double bestObservedVelHoriz;
    public double bestObservedVelVert;
    public long velocityCheckStartMs;
    public int velocityCheckTicks;

    // Timer & Blink token bucket
    public long lastMovePacketMs;
    public double timerBalanceMs;

    // Combat & rotation telemetry
    public long lastHitMs;
    public int lastHitTick;
    public UUID lastHitTargetUuid;
    public int sameTickHitCount;
    public float preHitYaw, preHitPitch;
    public float hitYaw, hitPitch;
    public boolean pendingSnapBackCheck;
    public int gcdViolations;
    public int linearAimStreak;
    public int critSpoofStreak;

    // Click, Digging, Placement & Tower state
    public final Deque<Long> clickTimesMs = new ArrayDeque<>(40);
    public long lastDigActionMs;

    public String diggingWorld;
    public int diggingBlockX, diggingBlockY, diggingBlockZ;
    public long blockBreakStartMs;
    public int lastBreakTick;
    public int sameTickBreakCount;
    public final Deque<Long> breakTimesMs = new ArrayDeque<>(32);

    public int lastPlaceTick;
    public int sameTickPlaceCount;
    public long lastPlaceMs;
    public int fastPlaceBurstStreak;
    public final Deque<Long> placeTimesMs = new ArrayDeque<>(28);

    public int lastTowerX, lastTowerY, lastTowerZ;
    public long lastTowerPlaceMs;
    public int towerStreak;

    public int safeWalkEdgeStreak;
    public int scaffoldStreak;

    // Backtrack hitbox ring buffer (used when OTHER players attack this player)
    public final Deque<BoxSnapshot> hitboxHistory = new ArrayDeque<>(16);

    // Per-check VL & consecutive confirmation buffers
    private final Map<CheckType, Double> vls = new EnumMap<>(CheckType.class);
    private final Map<CheckType, Double> buffers = new EnumMap<>(CheckType.class);
    private final Map<CheckType, Long> lastAlertMs = new EnumMap<>(CheckType.class);
    public boolean testMode;

    public PlayerPhysicsState(UUID uuid) {
        this.uuid = uuid;
    }

    public UUID getUuid() { return uuid; }

    public double getVl(CheckType type) {
        return vls.getOrDefault(type, 0.0);
    }

    public double addVl(CheckType type, double delta, double cap) {
        double next = Math.min(cap, Math.max(0.0, getVl(type) + delta));
        vls.put(type, next);
        return next;
    }

    public void setVl(CheckType type, double value) {
        if (value <= 0.0) vls.remove(type);
        else vls.put(type, value);
    }

    public void decayAll(double amount) {
        for (CheckType type : CheckType.values()) {
            double cur = getVl(type);
            if (cur > 0.0) {
                setVl(type, Math.max(0.0, cur - amount));
            }
            double buf = getBuffer(type);
            if (buf > 0.0) {
                buffers.put(type, Math.max(0.0, buf - 0.5));
            }
        }
    }

    public double getTotalVl() {
        double sum = 0.0;
        for (double v : vls.values()) sum += v;
        return sum;
    }

    public void resetAllVls() {
        vls.clear();
        buffers.clear();
        setbackLockUntilMs = 0L;
    }

    public double getBuffer(CheckType type) {
        return buffers.getOrDefault(type, 0.0);
    }

    public double incBuffer(CheckType type, double amount) {
        double next = getBuffer(type) + amount;
        buffers.put(type, next);
        return next;
    }

    public void decayBuffer(CheckType type, double amount) {
        double next = Math.max(0.0, getBuffer(type) - amount);
        if (next <= 0.0) buffers.remove(type);
        else buffers.put(type, next);
    }

    public boolean canAlertNow(CheckType type, long cooldownMs) {
        long now = System.currentTimeMillis();
        Long last = lastAlertMs.get(type);
        if (last != null && (now - last) < cooldownMs) return false;
        lastAlertMs.put(type, now);
        return true;
    }

    public void recordHitbox(BoundingBox box) {
        long now = System.currentTimeMillis();
        hitboxHistory.addLast(new BoxSnapshot(now, box.clone()));
        while (hitboxHistory.size() > 12) {
            hitboxHistory.removeFirst();
        }
    }

    public void resetDigTarget() {
        diggingWorld = null;
        blockBreakStartMs = 0L;
    }
}
