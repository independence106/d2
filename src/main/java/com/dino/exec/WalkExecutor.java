package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

public class WalkExecutor extends MovementExecutor {

    private static final float SPRINT_JUMP_MIN_DISTANCE_SQUARED = 4.0f;
    private static final double PRECISE_NEXT_DECEL_HDIST_SQUARED = 9.0;
    private static final float ANTICIPATION_BLEND = 0.35f;
    private static final float ANTICIPATION_RANGE_SQUARED = 4.0f;
    /** Cap on ticks modeled for the run-through-turn sim (aligns in ~ceil(|turn|/45)+2). */
    private static final int MAX_SIM_TICKS = 32;

    public WalkExecutor() {}

    @Override
    public void onInit(Protocol.Move move, int index, Protocol.Path path) {
        super.onInit(move, index, path);
        stuckTickLimit = 35;
    }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        WorldClient w = world();
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;

        float targetYaw = yawTo(player, move.exit);

        // Turn anticipation: when close to the exit and the next move is a walk,
        // blend the target yaw toward the next segment's heading so the bot begins
        // rotating before it reaches the corner instead of stopping to pivot.
        // Sim-gated: if rolling the blended yaw forward would collide with an
        // inside wall or drift wide of the arrival envelope, fall back to the
        // un-blended yaw for this tick (no corner-cutting).
        double distSq = horizontalDistanceSquared(player, move.exit);
        Protocol.Move nextMove = (path != null && index + 1 < path.moves.size())
            ? path.moves.get(index + 1) : null;
        if (distSq < ANTICIPATION_RANGE_SQUARED && nextMove != null && isWalkMovement(nextMove.kind)) {
            float blendedYaw = targetYaw;
            float nextYaw = yawTo(player, nextMove.exit);
            float diff = MovementSimulator.wrapDegrees(nextYaw - targetYaw);
            if (Math.abs(diff) > 1.0f) {
                blendedYaw = targetYaw + diff * ANTICIPATION_BLEND;
                if (w == null || simulator.anticipationTrajectoryClear(w, player, move, blendedYaw)) {
                    targetYaw = blendedYaw;
                }
            }
        }

        float turnedYaw = smoothTurnToward(player.rotationYaw, targetYaw, MAX_YAW_RATE);
        float yawError = Math.abs(MovementSimulator.wrapDegrees(targetYaw - player.rotationYaw));

        if (!walkMayAdvance(distSq, yawError)) {
            // Turning. Pivoting in place (forward=false) breaks sprint in 1.8.9,
            // killing sprint-jump on the next segment. Instead, ask the sim whether
            // holding forward+sprint through the turn reaches the exit cleanly
            // (arrival + collision-free). If the sim says yes, keep moving so sprint
            // is preserved; if no (would drift/collide), pivot in place. The sim is
            // the sole arbiter — no yaw threshold. It is rotation-AGNOSTIC (takes a
            // yaw schedule), so the rotation system can be swapped later untouched.
            // Only hold sprint through the turn when the NEXT move is also a walk —
            // preserving sprint only helps when the next segment will sprint-jump.
            // A precise-launch next move (ASCEND/NEO/DROP/etc.) needs a near-settled,
            // low-momentum entry; feeding it residual sprint would poison its launch.
            if (w != null && nextMove != null && isWalkMovement(nextMove.kind)
                && mayHoldSprintThroughTurn(w, player, targetYaw, move.exit)) {
                lastFrame = movementFrame(turnedYaw, null, true, 0.0, false, true, false);
                return monitorProgress(move.exit);
            }
            lastFrame = InputFrame.face(turnedYaw);
            return monitorProgress(move.exit);
        }
        boolean sprint = Math.abs(yawError) <= 80f;

        // Sprint-jump on flat ground when enabled, safe, and far enough from the exit
        // that we won't overshoot. Sim-gated so it can't poison a precise-launch move.
        boolean wantJump = allowSprintJump && sprint && player.onGround
            && distSq > SPRINT_JUMP_MIN_DISTANCE_SQUARED
            && hasHeadroom(player)
            && !nearPreciseLaunchBoundary(player, move, nextMove);
        boolean jump = wantJump && (w == null || simulator.sprintJumpLandsClean(w, player, move, nextMove));

        // Predictive step-jump: jump to clear terrain the merged segment crosses but
        // that the bot can't auto-step (step-assist is only 0.6; a 1-block step needs
        // a jump). This mirrors what simWalkSegment assumes when it validates a merge:
        // jump when below the target Y (net uphill) OR when blocked by a step ahead.
        // Without this, a merged segment with a mid-step causes the bot to grind into
        // the wall and stall ("made no progress").
        if (!jump && player.onGround && w != null && hasHeadroom(player)) {
            // Case 1: net uphill — the target is above us (simWalkSegment jumps here).
            boolean belowTarget = player.getEntityBoundingBox().minY < move.exit.y - 0.1;
            // Case 2: blocked ahead — a solid block at feet-level in our heading that
            // step-assist can't clear (a full 1-block step-up mid-segment).
            boolean stepAhead = isStepAhead(w, player, turnedYaw);
            if ((belowTarget || stepAhead) && distSq > 0.5) {
                jump = true;
            }
        }

        lastFrame = movementFrame(turnedYaw, null, true, 0.0, jump, sprint, false);
        return monitorProgress(move.exit);
    }

    /**
     * Detects a solid block at feet-level ahead of the bot that step-assist (0.6)
     * can't clear — i.e., a full 1-block step-up that needs a jump. Checks the block
     * one cell ahead in the bot's facing direction, at the bot's feet + 1 level.
     */
    private boolean isStepAhead(net.minecraft.client.multiplayer.WorldClient world,
                                EntityPlayerSP player, float yaw) {
        // Compute the cell one block ahead in the yaw direction.
        double rad = Math.toRadians(yaw);
        double aheadX = player.posX - Math.sin(rad) * 1.0;
        double aheadZ = player.posZ + Math.cos(rad) * 1.0;
        int bx = net.minecraft.util.MathHelper.floor_double(aheadX);
        int bz = net.minecraft.util.MathHelper.floor_double(aheadZ);
        int by = net.minecraft.util.MathHelper.floor_double(player.getEntityBoundingBox().minY);
        // The block at feet level ahead — if it's solid (and the one above it is air),
        // it's a step-up that needs a jump.
        net.minecraft.util.BlockPos pos = new net.minecraft.util.BlockPos(bx, by, bz);
        net.minecraft.block.state.IBlockState state = world.getBlockState(pos);
        net.minecraft.block.Block block = state.getBlock();
        if (block == null || block == net.minecraft.init.Blocks.air) return false;
        // Check it's actually a step (solid below, air above for headroom).
        net.minecraft.util.BlockPos above = new net.minecraft.util.BlockPos(bx, by + 1, bz);
        return block.getCollisionBoundingBox(world, pos, state) != null
            && world.getBlockState(above).getBlock() == net.minecraft.init.Blocks.air;
    }

    /**
     * Builds the yaw schedule the bot WOULD follow turning toward targetYaw at
     * MAX_YAW_RATE, then asks the decoupled sim whether holding forward+sprint
     * through that schedule reaches the exit cell and stays collision-free
     * (settled, not a transient pass). This is the ONE place that knows the
     * rotation algorithm; swap smoothTurnToward for a different system here and
     * the sim stays unchanged.
     */
    private boolean mayHoldSprintThroughTurn(WorldClient world, EntityPlayerSP player,
                                             float targetYaw, Protocol.Vec exit) {
        float absDelta = Math.abs(MovementSimulator.wrapDegrees(targetYaw - player.rotationYaw));
        // Schedule length = ticks to align + 2 buffer. Bounds the sim cost and
        // over-approximation. Capped at MAX_SIM_TICKS.
        int ticks = (int)Math.ceil(absDelta / MAX_YAW_RATE) + 2;
        if (ticks > MAX_SIM_TICKS) ticks = MAX_SIM_TICKS;
        float[] yaws = new float[ticks];
        float simYaw = player.rotationYaw;
        for (int i = 0; i < ticks; i++) {
            simYaw = smoothTurnToward(simYaw, targetYaw, MAX_YAW_RATE);
            yaws[i] = simYaw;
        }
        return simulator.simForwardThroughYaws(world, player, yaws, exit.x, exit.y, exit.z);
    }

    /**
     * Returns true when the bot is close enough to the exit that the next move
     * (a precise-launch kind) needs a clean, near-settled entry. In that band we
     * suppress sprint-jumping entirely so carryover velocity can bleed off.
     */
    private boolean nearPreciseLaunchBoundary(EntityPlayerSP player, Protocol.Move move, Protocol.Move next) {
        if (next == null || !MovementSimulator.isPreciseLaunchKind(next.kind)) return false;
        double distSq = horizontalDistanceSquared(player, move.exit);
        return distSq <= PRECISE_NEXT_DECEL_HDIST_SQUARED;
    }

    static boolean walkMayAdvance(double hDistSq, float yawError) {
        if (!Double.isFinite(hDistSq) || hDistSq < 0.0 || Float.isNaN(yawError) || Float.isInfinite(yawError)) return false;
        float e = Math.abs(yawError);
        if (hDistSq <= 0.36) return e <= 18f;
        if (hDistSq <= 2.25) return e <= 80f;
        return e <= 80f;
    }

    static boolean isWalkMovement(Protocol.MovementKind kind) {
        return kind == Protocol.MovementKind.WALK || kind == Protocol.MovementKind.DIAGONAL_WALK;
    }
}
