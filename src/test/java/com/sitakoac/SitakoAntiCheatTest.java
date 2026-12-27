package com.sitakoac;

import com.sitakoac.checks.CombatChecks;
import com.sitakoac.checks.MovementChecks;
import com.sitakoac.database.AcDatabase;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.engine.ViolationEngine.Stage;
import com.sitakoac.model.CheckType;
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
    void testThreeStageProgressiveEscalationAndDecay(@TempDir Path tempDir) throws Exception {
        AcDatabase db = new AcDatabase(new File(tempDir.toFile(), "ac.db"), Logger.getAnonymousLogger());
        db.init();
        try {
            ViolationEngine ve = new ViolationEngine(null, db);
            PlayerPhysicsState st = new PlayerPhysicsState(UUID.randomUUID());

            // 0 -> 1.0: below softVl (2.0) => NONE
            var r1 = ve.escalatePure(st, CheckType.FLYA, 1.0);
            assertEquals(Stage.NONE, r1.stage());
            assertFalse(r1.shouldCancel());

            // 1.0 -> 2.0: Stage 1 SOFT_DETECT
            var r2 = ve.escalatePure(st, CheckType.FLYA, 1.0);
            assertEquals(Stage.SOFT_DETECT, r2.stage());
            assertTrue(r2.shouldCancel());

            // 2.0 -> 5.0: Stage 2 HARD_SETBACK (stronger TP back!)
            var r3 = ve.escalatePure(st, CheckType.FLYA, 3.0);
            assertEquals(Stage.HARD_SETBACK, r3.stage());
            assertEquals(5.0, r3.newVl(), 1e-6);
            assertTrue(r3.shouldCancel());

            // 5.0 -> 10.0: Stage 3 PUNISH_KICK!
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
    void testPhysicsCombatAndStatisticalMath() {
        // Gravity prediction: from 0.42 jump tick -> next tick ~(0.42 - 0.08) * 0.98 = 0.3332
        double nextY = MovementChecks.predictNextDeltaY(0.42);
        assertEquals(0.3332, nextY, 0.001);

        // Angle wrap
        assertEquals(-20.0f, MovementChecks.wrapAngleDelta(340.0f), 1e-4f);
        assertEquals(20.0f, MovementChecks.wrapAngleDelta(-340.0f), 1e-4f);

        // ReachA 3D eye-to-AABB distance
        BoundingBox targetBox = new BoundingBox(3.7, 64.0, -0.3, 4.3, 65.8, 0.3);
        double dist = CombatChecks.distanceToExpandedBox(new Vector(0.0, 65.62, 0.0), targetBox, 0.12);
        assertEquals(3.58, dist, 0.02); // > 3.35 reach!

        // SilentAuraA look angle
        double directAngle = CombatChecks.computeLookAngleDegrees(new Vector(1, 0, 0), new Vector(3, 0, 0));
        double behindAngle = CombatChecks.computeLookAngleDegrees(new Vector(-1, 0, 0), new Vector(3, 0, 0));
        assertEquals(0.0, directAngle, 0.01);
        assertEquals(180.0, behindAngle, 0.01);

        // AimAssistA GCD: quantized mouse step (0.15 * 4 = 0.60, 0.15 * 7 = 1.05 -> GCD 0.15)
        double mouseGcd = CombatChecks.computeFloatGcd(0.60, 1.05);
        assertTrue(mouseGcd > 0.14);

        // AutoClickerA stdDev: constant 50ms macro (< 1ms) vs human jitter (> 10ms)
        List<Long> macroClicks = new ArrayList<>();
        List<Long> humanClicks = new ArrayList<>();
        long t1 = 1000L, t2 = 1000L;
        int[] humanOffsets = {65, 92, 54, 110, 72, 85, 48, 120, 61, 95, 77, 105, 58, 88, 70, 115, 62, 99, 55, 84};
        for (int i = 0; i < humanOffsets.length; i++) {
            t1 += 50;
            macroClicks.add(t1);
            t2 += humanOffsets[i];
            humanClicks.add(t2);
        }
        assertTrue(CombatChecks.computeClickIntervalStdDev(macroClicks) < 1.0);
        assertTrue(CombatChecks.computeClickIntervalStdDev(humanClicks) > 15.0);
    }
}
