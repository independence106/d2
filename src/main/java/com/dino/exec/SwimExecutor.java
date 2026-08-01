package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;

public class SwimExecutor extends MovementExecutor {

    private boolean swimEnteredWater;

    public SwimExecutor() {}
    @Override public void onInit(Protocol.Move move, int index, Protocol.Path path) { super.onInit(move, index, path); swimEnteredWater = false; stuckTickLimit = 80; }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;
        if (player.isInLava()) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (player.isInWater()) {
            swimEnteredWater = true;
            if (player.getAir() <= 40) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        } else {
            DrySwimPhase phase = drySwimPhase(player.posX, player.getEntityBoundingBox().minY, player.posZ, player.onGround, swimEnteredWater, move.entry, move.exit);
            if (phase == DrySwimPhase.INVALID) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        }
        lastFrame = swimFrame(player.rotationYaw, player.rotationPitch, move.exit.x - player.posX, move.exit.y - player.getEntityBoundingBox().minY, move.exit.z - player.posZ);
        return monitorProgress(move.exit);
    }
    @Override protected void reset() { super.reset(); swimEnteredWater = false; }

    enum DrySwimPhase { ENTRY, EXIT, INVALID }

    static DrySwimPhase drySwimPhase(double x, double y, double z, boolean onGround, boolean entered, Protocol.Vec entry, Protocol.Vec exit) {
        if (!onGround || entry == null || exit == null) return DrySwimPhase.INVALID;
        boolean nearEntry = withinExit(x, y, z, entry, 0.72, 0.65);
        boolean nearExit = withinExit(x, y, z, exit, 0.72, 0.65);
        if (entered) return nearExit ? DrySwimPhase.EXIT : DrySwimPhase.INVALID;
        if (nearEntry) return DrySwimPhase.ENTRY;
        return nearExit ? DrySwimPhase.EXIT : DrySwimPhase.INVALID;
    }

    private static boolean withinExit(double x, double y, double z, Protocol.Vec t, double hTol, double vTol) {
        double dx = x - t.x, dy = y - t.y, dz = z - t.z;
        return dx * dx + dz * dz <= hTol * hTol && Math.abs(dy) <= vTol;
    }

    static InputFrame swimFrame(float cy, float cp, double dx, double dy, double dz) {
        double hSq = dx * dx + dz * dz;
        float dyaw = hSq < 0.0025 ? cy : MovementSimulator.yawTo(0, 0, dx, dz);
        float tyaw = smoothTurnToward(cy, dyaw, MAX_YAW_RATE);
        double h = Math.sqrt(hSq);
        float dpitch = clamp((float)-Math.toDegrees(Math.atan2(dy, h)), -75f, 75f);
        float tpitch = smoothTurnTowardPitch(cp, dpitch, MAX_PITCH_RATE);
        return movementFrame(tyaw, tpitch, hSq >= 0.0025, 0.0, dy > 0.05, false, false);
    }
}
