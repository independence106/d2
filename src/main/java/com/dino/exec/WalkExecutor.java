package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

public class WalkExecutor extends MovementExecutor {

    private static final float SPRINT_JUMP_MIN_DISTANCE_SQUARED = 4.0f;
    private static final double PRECISE_NEXT_DECEL_HDIST_SQUARED = 9.0;
    private static final float ANTICIPATION_BLEND = 0.35f;
    private static final float ANTICIPATION_RANGE_SQUARED = 4.0f;
    /** How many ticks of rotation to model for the run-through-turn sim. */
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
            // Turning. Stopping to pivot (face-only, forward=false) breaks sprint in
            // 1.8.9, which kills sprint-jump on the following segment. Instead, hold
            // forward+sprint through the turn IF the sim confirms the run-through
            // trajectory is collision-free. Fall back to face-only if it would hit a
            // wall or drift off. The sim is decoupled (takes a yaw schedule), so the
            // rotation system can be swapped later without touching it.
            if (w != null && mayHoldSprintThroughTurn(w, player, targetYaw)) {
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
        lastFrame = movementFrame(turnedYaw, null, true, 0.0, jump, sprint, false);
        return monitorProgress(move.exit);
    }

    /**
     * Builds the yaw schedule the bot WOULD follow turning toward targetYaw at
     * MAX_YAW_RATE, then asks the decoupled sim whether holding forward+sprint
     * through that schedule is collision-free. This is the ONE place that knows
     * the rotation algorithm; swap smoothTurnToward for a different system here
     * and the sim stays unchanged.
     */
    private boolean mayHoldSprintThroughTurn(WorldClient world, EntityPlayerSP player,
                                             float targetYaw) {
        float wrappedDelta = MovementSimulator.wrapDegrees(targetYaw - player.rotationYaw);
        float absDelta = Math.abs(wrappedDelta);
        // Too sharp to run through safely — a >135° swing drives the bot backward
        // / off ledges during the turn. Fall back to face-only pivot.
        if (absDelta > 135.0f) return false;
        // Schedule length = ticks to align + 2 buffer. Bounds the over-approximation
        // (the bot exits the turn branch once aligned) and avoids a wasteful 32-tick
        // sim for small turns. Capped at MAX_SIM_TICKS as a hard ceiling.
        int ticks = (int)Math.ceil(absDelta / MAX_YAW_RATE) + 2;
        if (ticks > MAX_SIM_TICKS) ticks = MAX_SIM_TICKS;
        // Model the rotation: cap each tick at MAX_YAW_RATE toward target.
        float[] yaws = new float[ticks];
        float simYaw = player.rotationYaw;
        for (int i = 0; i < ticks; i++) {
            simYaw = smoothTurnToward(simYaw, targetYaw, MAX_YAW_RATE);
            yaws[i] = simYaw;
        }
        return simulator.simForwardThroughYaws(world, player, yaws);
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
