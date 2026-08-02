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

            // Not yet aligned: just turn toward the launch heading.
            if (error > 12f) { lastFrame = InputFrame.face(turnedYaw); return TickResult.CONTINUE; }

            // Aligned. Probe both launches from the live ground state and pick
            // the first the sim confirms lands. Jump-first (per design): the sim
            // is the arbiter, so a landing plan must exist before we leave the edge.
            MovementSimulator.DropPlan jumpPlan = simulator.probeDropLaunch(w, player, move, true);
            if (jumpPlan != null) {
                dropPlan = jumpPlan;
                planTicks = 0;
                lastFrame = movementFrame(turnedYaw, null, true, 0.0, true, false, false);
                return TickResult.CONTINUE;
            }
            MovementSimulator.DropPlan walkPlan = simulator.probeDropLaunch(w, player, move, false);
            if (walkPlan != null) {
                dropPlan = walkPlan;
                planTicks = 0;
                lastFrame = movementFrame(turnedYaw, null, true, 0.0, false, false, false);
                return TickResult.CONTINUE;
            }

            // Neither launch lands from the current speed: approaching too fast.
            // Coast this tick (no forward, no sprint, NO sneak) to bleed speed,
            // then re-probe next tick.
            lastFrame = InputFrame.face(turnedYaw);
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
}
