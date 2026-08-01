package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;

public class TowerExecutor extends MovementExecutor {

    private boolean towerJumpIssued;
    private boolean towerWasAirborne;

    public TowerExecutor() {}
    @Override public void onInit(Protocol.Move move, int index, Protocol.Path path) { super.onInit(move, index, path); towerJumpIssued = false; towerWasAirborne = false; stuckTickLimit = 110; }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;
        float targetPitch = 82f;
        float turnedPitch = smoothTurnTowardPitch(player.rotationPitch, targetPitch, MAX_PITCH_RATE);
        if (!towerJumpIssued) {
            if (!player.onGround) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            if (!nearEntry(player, move.entry)) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            if (Math.abs(targetPitch - player.rotationPitch) > 5f) { lastFrame = movementFrame(player.rotationYaw, turnedPitch, false, 0.0, false, false, false); return TickResult.CONTINUE; }
            towerJumpIssued = true;
            lastFrame = movementFrame(player.rotationYaw, turnedPitch, false, 0.0, true, false, false);
            return TickResult.CONTINUE;
        }
        if (!player.onGround) towerWasAirborne = true;
        if (towerWasAirborne && player.onGround) {
            if (groundedInTargetBlock(player, move.exit)) { lastFrame = InputFrame.IDLE; return TickResult.COMPLETE; }
            lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL;
        }
        if (!towerWasAirborne && movementTicks > 8) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (player.getEntityBoundingBox().minY < move.entry.y - 0.5) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        lastFrame = movementFrame(player.rotationYaw, turnedPitch, false, 0.0, false, false, false);
        return TickResult.CONTINUE;
    }
    @Override protected void reset() { super.reset(); towerJumpIssued = false; towerWasAirborne = false; }

    private static boolean nearEntry(EntityPlayerSP p, Protocol.Vec entry) {
        double dx = p.posX - entry.x, dz = p.posZ - entry.z;
        return dx * dx + dz * dz <= 0.38 * 0.38 && Math.abs(p.getEntityBoundingBox().minY - entry.y) <= 0.3;
    }
}
