package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

public class DropExecutor extends MovementExecutor {

    private MovementSimulator.DropPlan dropPlan;
    private boolean dropWasAirborne;

    public DropExecutor() {}

    @Override
    public void onInit(Protocol.Move move, int index, Protocol.Path path) {
        super.onInit(move, index, path);
        dropPlan = null; dropWasAirborne = false; stuckTickLimit = 100;
    }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        WorldClient w = world();
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null || w == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;

        if (player.getEntityBoundingBox().minY < move.exit.y - 2.25) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }

        float approachYaw = MovementSimulator.yawTo(move.entry.x, move.entry.z, move.exit.x, move.exit.z);

        if (player.onGround) {
            if (dropWasAirborne) {
                if (groundedInTargetBlock(player, move.exit)) { lastFrame = InputFrame.IDLE; return TickResult.COMPLETE; }
                lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL;
            }
            float turnedYaw = smoothTurnToward(player.rotationYaw, approachYaw, 12f);
            float error = Math.abs(MovementSimulator.wrapDegrees(approachYaw - player.rotationYaw));
            if (!dropReadyForApproach(player.motionX, player.motionZ)) { lastFrame = holdSneak(turnedYaw); return TickResult.CONTINUE; }
            if (error > 12f) { lastFrame = InputFrame.face(turnedYaw); }
            else { lastFrame = movementFrame(turnedYaw, null, true, 0.0, false, false, false); }
            return TickResult.CONTINUE;
        }

        dropWasAirborne = true;
        if (dropPlan == null) {
            dropPlan = simulator.findDropAir(w, player, move);
            planTicks = 0;
            if (dropPlan == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        }
        if (planTicks >= dropPlan.expectedLandingTicks) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }

        boolean fwd = dropPlan.forwardAt(planTicks) > 0.05;
        boolean left = dropPlan.strafeAt(planTicks) > 0.05;
        boolean right = dropPlan.strafeAt(planTicks) < -0.05;
        planTicks++;
        lastFrame = signedMovementFrame(dropPlan.yaw, fwd, left, right, false);
        return TickResult.CONTINUE;
    }

    @Override
    protected void reset() { super.reset(); dropPlan = null; dropWasAirborne = false; }

    static boolean dropReadyForApproach(double mx, double mz) {
        if (Double.isNaN(mx) || Double.isInfinite(mx) || Double.isNaN(mz) || Double.isInfinite(mz)) return false;
        return mx * mx + mz * mz <= 0.0025;
    }
}
