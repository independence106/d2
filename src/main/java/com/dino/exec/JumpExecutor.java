package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

public class JumpExecutor extends MovementExecutor {

    private MovementSimulator.JumpPlan jumpPlan;
    private boolean jumpLaunched;
    private boolean wasAirborne;
    private int groundedAfterFlightTicks;

    public JumpExecutor() {}

    @Override
    public void onInit(Protocol.Move move, int index, Protocol.Path path) {
        super.onInit(move, index, path);
        jumpPlan = null; jumpLaunched = false; wasAirborne = false; groundedAfterFlightTicks = 0;
        stuckTickLimit = 120;
    }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        WorldClient w = world();
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null || w == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;

        String unsupported = simulator.unsupportedPhysicsReason(player);
        if (unsupported != null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }

        float desiredYaw = jumpPlan == null ? yawTo(player, move.exit) : jumpPlan.yaw;
        float turnedYaw = smoothTurnToward(player.rotationYaw, desiredYaw, 16f);
        float yawError = Math.abs(MovementSimulator.wrapDegrees(desiredYaw - player.rotationYaw));
        if (!jumpLaunched && yawError > 5f) { lastFrame = InputFrame.face(turnedYaw); return TickResult.CONTINUE; }

        if (jumpPlan == null) {
            jumpPlan = simulator.findJump(w, player, move);
            if (jumpPlan == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            desiredYaw = jumpPlan.yaw;
            turnedYaw = smoothTurnToward(player.rotationYaw, desiredYaw, 16f);
        }

        boolean jump = planTicks == jumpPlan.runUpTicks;
        if (jump && !player.onGround) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (jump) jumpLaunched = true;
        if (jumpLaunched && !player.onGround) wasAirborne = true;

        if (wasAirborne && player.onGround) {
            groundedAfterFlightTicks++;
            if (groundedInTargetBlock(player, move.exit)) { lastFrame = InputFrame.IDLE; return TickResult.COMPLETE; }
            if (groundedAfterFlightTicks >= 2) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        }
        if (player.getEntityBoundingBox().minY < move.exit.y - 2.25) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (jumpLaunched && planTicks > jumpPlan.expectedLandingTick + 24) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }

        boolean forward = planTicks < jumpPlan.releaseForwardTick;
        boolean sprint = jumpPlan.sprint && forward;
        planTicks++;
        lastFrame = movementFrame(turnedYaw, null, forward, jumpPlan.strafe, jump, sprint, false);
        return TickResult.CONTINUE;
    }

    @Override
    protected void reset() { super.reset(); jumpPlan = null; jumpLaunched = false; wasAirborne = false; groundedAfterFlightTicks = 0; }
}
