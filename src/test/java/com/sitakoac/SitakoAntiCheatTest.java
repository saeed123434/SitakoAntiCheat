package com.sitakoac;

import com.sitakoac.checks.CombatChecks;
import com.sitakoac.checks.MovementChecks;
import com.sitakoac.checks.WorldChecks;
import com.sitakoac.database.AcDatabase;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.engine.ViolationEngine.Stage;
import com.sitakoac.model.CheckType;
import org.bukkit.Material;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class SitakoAntiCheatTest {

    @Test
    void testThreeStageProgressiveEscalationAndAll27Checks(@TempDir Path tempDir) throws Exception {
        AcDatabase db = new AcDatabase(new File(tempDir.toFile(), "ac.db"), Logger.getAnonymousLogger());
        db.init();
        try {
            ViolationEngine ve = new ViolationEngine(null, db);
            PlayerPhysicsState st = new PlayerPhysicsState(UUID.randomUUID());

            // Verify all 27 checks load cleanly with ordered thresholds
            assertEquals(27, CheckType.values().length);
            for (CheckType type : CheckType.values()) {
                var cc = ve.getCheckConfig(type);
                assertNotNull(cc);
                assertTrue(cc.enabled);
                assertTrue(cc.softVl > 0.0 && cc.softVl < cc.hardVl && cc.hardVl < cc.maxVl,
                        "Invalid default VL thresholds for " + type.name());
            }

            // 0 -> 1.0: below softVl (2.0) => NONE
            var r1 = ve.escalatePure(st, CheckType.FLYA, 1.0);
            assertEquals(Stage.NONE, r1.stage());
            assertFalse(r1.shouldCancel());

            // 1.0 -> 2.0: Stage 1 SOFT_DETECT
            var r2 = ve.escalatePure(st, CheckType.FLYA, 1.0);
            assertEquals(Stage.SOFT_DETECT, r2.stage());
            assertTrue(r2.shouldCancel());

            // 2.0 -> 5.0: Stage 2 HARD_SETBACK
            var r3 = ve.escalatePure(st, CheckType.FLYA, 3.0);
            assertEquals(Stage.HARD_SETBACK, r3.stage());
            assertEquals(5.0, r3.newVl(), 1e-6);
            assertTrue(r3.shouldCancel());

            // 5.0 -> 10.0: Stage 3 PUNISH_KICK
            var r4 = ve.escalatePure(st, CheckType.FLYA, 5.0);
            assertEquals(Stage.PUNISH_KICK, r4.stage());
            assertEquals(10.0, r4.newVl(), 1e-6);

            // Silent Alert-Only Mode disables cancels cleanly
            ve.setEnforcementEnabled(false);
            var rSilent = ve.escalatePure(st, CheckType.SPEEDA, 5.0);
            assertEquals(Stage.HARD_SETBACK, rSilent.stage());
            assertFalse(rSilent.shouldCancel());

            // VL Decay reduces cleanly
            st.decayAll(2.5);
            assertEquals(7.5, st.getVl(CheckType.FLYA), 1e-6);

            // SQLite logging & kick count round-trip
            db.logViolation(st.getUuid(), "Cheater1", "Fly (A)", 10.0, 10.0, 95, 20.0, true, "dY=0.000");
            assertEquals(1, db.countKicks(st.getUuid()));
            var logs = db.queryLogs("cheater1", 1, 10);
            assertEquals(1, logs.size());
            assertEquals("Fly (A)", logs.get(0).checkName());
            assertTrue(logs.get(0).punished());
        } finally {
            db.close();
        }
    }

    @Test
    void testFlightPhysicsZeroFalsePositivesAndFullCheatDetection() {
        // 1. Legit vanilla jump arc (12 air ticks): MUST produce 0.0 gravity defiance and null ascent flag!
        double dY = 0.42;
        int ascentTicks = 1;
        for (int airTick = 1; airTick <= 12; airTick++) {
            double nextDy = MovementChecks.predictNextDeltaY(dY);
            if (nextDy > 0.02) ascentTicks++;
            else ascentTicks = 0;

            double defiance = MovementChecks.computeGravityDefiance(nextDy, dY, airTick, 1.0);
            String ascentReason = MovementChecks.evaluateFlyAscent(nextDy, dY, airTick, ascentTicks, 0.54, 6, 1.0);
            assertEquals(0.0, defiance, 1e-6, "False positive gravity defiance on legit tick " + airTick);
            assertNull(ascentReason, "False positive ascent on legit tick " + airTick);
            dY = nextDy;
        }

        // 2. Hover Flight (dY = 0.0 in mid-air): MUST flag FlyA even at 280ms ping (pingFactor=1.45)!
        assertTrue(MovementChecks.computeGravityDefiance(0.0, 0.0, 6, 1.0) > 0.07);
        assertTrue(MovementChecks.computeGravityDefiance(0.0, 0.0, 6, 1.45) > 0.07);

        // 3. Slow Glide Flight (steady dY = -0.05 in mid-air): MUST flag FlyA even at high ping!
        assertTrue(MovementChecks.computeGravityDefiance(-0.05, -0.05, 8, 1.0) > 0.07);
        assertTrue(MovementChecks.computeGravityDefiance(-0.05, -0.05, 8, 1.45) > 0.07);

        // 4. Steady Upward Flight (+0.30, +0.30, +0.30 — previously bypassed v1!): MUST flag BOTH FlyA & FlyB!
        assertTrue(MovementChecks.computeGravityDefiance(0.30, 0.30, 7, 1.0) > 0.08);
        assertNotNull(MovementChecks.evaluateFlyAscent(0.30, 0.30, 8, 8, 0.54, 6, 1.0));

        // 5. Mid-air AirJump (falling at -0.15, then jumping +0.42 at airTick=7): MUST flag FlyB!
        assertNotNull(MovementChecks.evaluateFlyAscent(0.42, -0.15, 7, 1, 0.54, 6, 1.0));

        // 6. HighJump (+0.85 single-tick launch): MUST flag FlyB!
        assertNotNull(MovementChecks.evaluateFlyAscent(0.85, 0.0, 1, 1, 0.54, 6, 1.0));
    }

    @Test
    void testVanillaBreakTimeFormula() {
        // Stone (hardness 1.5) by bare hand (wrong tool): 1.5 * 100 / 1.0 = 150 ticks = 7500ms
        double stoneHand = WorldChecks.computeVanillaBreakTimeMs(
                1.5f, Material.STONE, Material.AIR, false, 0, 0, 0, false, true);
        assertEquals(7500.0, stoneHand, 0.1);

        // Stone with Iron Pickaxe (speed 6): 1.5 * 30 / 6 = 7.5 -> ceil 8 ticks = 400ms
        double stoneIron = WorldChecks.computeVanillaBreakTimeMs(
                1.5f, Material.STONE, Material.IRON_PICKAXE, true, 0, 0, 0, false, true);
        assertEquals(400.0, stoneIron, 0.1);

        // Stone with Diamond Pickaxe + Efficiency V + Haste II: speed = (8 + 26) * 1.4 = 47.6 -> damage/tick > 1.0 => 0ms instamine!
        double stoneInstamine = WorldChecks.computeVanillaBreakTimeMs(
                1.5f, Material.STONE, Material.DIAMOND_PICKAXE, true, 5, 2, 0, false, true);
        assertEquals(0.0, stoneInstamine, 0.1);

        // Obsidian (hardness 50.0) with Diamond Pickaxe (speed 8): 50 * 30 / 8 = 187.5 -> ceil 188 ticks = 9400ms
        double obsidianDiamond = WorldChecks.computeVanillaBreakTimeMs(
                50.0f, Material.OBSIDIAN, Material.DIAMOND_PICKAXE, true, 0, 0, 0, false, true);
        assertEquals(9400.0, obsidianDiamond, 0.1);

        // Obsidian with Netherite Pickaxe + Efficiency V (speed 9 + 26 = 35): 50 * 30 / 35 = 42.85 -> 43 ticks = 2150ms
        double obsidianNetheriteEff5 = WorldChecks.computeVanillaBreakTimeMs(
                50.0f, Material.OBSIDIAN, Material.NETHERITE_PICKAXE, true, 5, 0, 0, false, true);
        assertEquals(2150.0, obsidianNetheriteEff5, 0.1);

        // Airborne penalty (5x slower)
        double stoneAirborne = WorldChecks.computeVanillaBreakTimeMs(
                1.5f, Material.STONE, Material.IRON_PICKAXE, true, 0, 0, 0, false, false);
        assertEquals(1900.0, stoneAirborne, 50.1); // 37.5 -> 38 ticks = 1900ms

        // Zero-hardness block (Torch / Flower): 0ms instabreak
        double torch = WorldChecks.computeVanillaBreakTimeMs(
                0.0f, Material.TORCH, Material.AIR, false, 0, 0, 0, false, true);
        assertEquals(0.0, torch, 0.1);
    }

    @Test
    void testVelocityAntiKnockbackAndCombatMath() {
        // Legit full knockback -> false
        assertFalse(CombatChecks.isAntiKnockback(0.40, 0.36, 0.36, 0.34));
        // Legit Netherite-reduced knockback -> false
        assertFalse(CombatChecks.isAntiKnockback(0.24, 0.18, 0.36, 0.31));
        // Full 0% Anti-KB -> true
        assertTrue(CombatChecks.isAntiKnockback(0.40, 0.0, 0.36, 0.0));
        // Horizontal-only 0% Anti-KB -> true
        assertTrue(CombatChecks.isAntiKnockback(0.40, 0.01, 0.36, 0.35));
        // 10%/10% Velocity modifier cheat -> true
        assertTrue(CombatChecks.isAntiKnockback(0.40, 0.04, 0.36, 0.04));

        // Gravity prediction: from 0.42 jump tick -> next tick ~(0.42 - 0.08) * 0.98 = 0.3332
        double nextY = MovementChecks.predictNextDeltaY(0.42);
        assertEquals(0.3332, nextY, 0.001);

        // Angle wrap
        assertEquals(-20.0f, MovementChecks.wrapAngleDelta(340.0f), 1e-4f);
        assertEquals(20.0f, MovementChecks.wrapAngleDelta(-340.0f), 1e-4f);

        // ReachA 3D eye-to-AABB distance
        BoundingBox targetBox = new BoundingBox(3.7, 64.0, -0.3, 4.3, 65.8, 0.3);
        double dist = CombatChecks.distanceToExpandedBox(new Vector(0.0, 65.62, 0.0), targetBox, 0.12);
        assertEquals(3.58, dist, 0.02); // > 3.15 reach!

        // SilentAuraA look angle
        double directAngle = CombatChecks.computeLookAngleDegrees(new Vector(1, 0, 0), new Vector(3, 0, 0));
        double behindAngle = CombatChecks.computeLookAngleDegrees(new Vector(-1, 0, 0), new Vector(3, 0, 0));
        assertEquals(0.0, directAngle, 0.01);
        assertEquals(180.0, behindAngle, 0.01);

        // AimAssistA GCD
        double mouseGcd = CombatChecks.computeFloatGcd(0.60, 1.05);
        assertTrue(mouseGcd > 0.14);

        // AutoClickerA stdDev
        List<Long> macroClicks = new ArrayList<>();
        List<Long> humanClicks = new ArrayList<>();
        long t1 = 1000L, t2 = 1000L;
        int[] humanOffsets = {65, 92, 54, 110, 72, 85, 48, 120, 61, 95, 77, 105, 58, 88, 70, 115, 62, 99, 55, 84};
        for (int offset : humanOffsets) {
            t1 += 50;
            macroClicks.add(t1);
            t2 += offset;
            humanClicks.add(t2);
        }
        assertTrue(CombatChecks.computeClickIntervalStdDev(macroClicks) < 1.0);
        assertTrue(CombatChecks.computeClickIntervalStdDev(humanClicks) > 15.0);
    }
}
