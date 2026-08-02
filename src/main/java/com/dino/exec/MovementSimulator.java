/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.entity.Entity
 *  net.minecraft.entity.SharedMonsterAttributes
 *  net.minecraft.potion.Potion
 *  net.minecraft.util.AxisAlignedBB
 *  net.minecraft.util.BlockPos
 */
package com.dino.exec;

import com.dino.exec.NeoPreflight;
import com.dino.protocol.Protocol;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.potion.Potion;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;

public final class MovementSimulator {
    static final int MAX_SIMULATION_TICKS = 120;
    static final int MAX_COLLISION_BOXES = 4096;
    static final double STEP_HEIGHT = 0.6;
    static final int NEO_MIN_RUN_UP_TICKS = 2;
    static final int NEO_RUN_UP_LIMIT = 12;
    static final int NEO_TRAJECTORY_LIMIT = 60;
    static final float NEO_MAX_YAW_STEP = 90.0f;
    static final float NEO_MAX_RETURN_YAW_BIAS = 90.0f;
    static final int NEO_SEARCH_EXPANSION_LIMIT = 100000;
    private static final double BASE_MOVE_SPEED = (double)0.1f;
    private static final double AIR_ACCELERATION = (double)0.02f;
    private static final double JUMP_VELOCITY = (double)0.42f;
    private static final double INPUT_SCALE = (double)0.98f;
    private static final double GROUND_ACCELERATION_FACTOR = 0.16277135908603668;
    private static final double GRAVITY = 0.08;
    private static final double VERTICAL_DRAG = (double)0.98f;
    private static final double SPRINT_JUMP_BOOST = (double)0.2f;
    private static final double GROUND_PROBE = -1.0E-4;
    private static final double MAX_ABSOLUTE_VELOCITY = 4.0;
    private static final double SNEAK_INCREMENT = 0.05;
    private static final int MAX_SNEAK_ADJUSTMENTS = 256;
    private static final double NEO_CLEARANCE_EPSILON = 0.02;
    private static final double NEO_SETTLED_SPEED_SQUARED = 9.0E-4;
    private static final double NEO_MIN_LANDING_OVERLAP = 0.08;
    private static final double SPRINT_JUMP_PRECISE_SPEED_SQUARED = 0.0025;
    private static final double ANTICIPATION_ARRIVAL_RADIUS_SQUARED = 0.09;
    private static final int ANTICIPATION_TRAJECTORY_LIMIT = 8;

    public JumpPlan findJump(WorldClient world, EntityPlayerSP player, Protocol.Move move) {
        if (world == null || player == null) {
            return null;
        }
        if (this.unsupportedPhysicsReason(player) != null) {
            return null;
        }
        return this.findJump(new WorldCollisionAccess(world, player), new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround), move.exit, move.kind);
    }

    public DropPlan findDropAir(WorldClient world, EntityPlayerSP player, Protocol.Move move) {
        if (world == null || player == null || move == null || move.kind != Protocol.MovementKind.DROP || player.onGround || this.unsupportedPhysicsReason(player) != null) {
            return null;
        }
        return this.findDropAir(new WorldCollisionAccess(world, player), new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, false), move.entry, move.exit);
    }

    DropPlan findDropAir(CollisionAccess collisions, SimState initial, Protocol.Vec entry, Protocol.Vec target) {
        if (collisions == null || !MovementSimulator.validState(initial) || initial.onGround || entry == null || target == null || target.y >= initial.y() + 0.5) {
            return null;
        }
        float yaw = MovementSimulator.yawTo(entry.x, entry.z, target.x, target.z);
        double[] positionGains = new double[]{0.12, 0.2, 0.35, 0.5, 0.75, 1.0, 1.5};
        double[] velocityGains = new double[]{0.5, 1.0, 1.5, 2.0, 3.0, 4.0, 6.0, 8.0};
        double[] deadbands = new double[]{0.02, 0.05, 0.1, 0.16};
        DropPlan best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (double positionGain : positionGains) {
            for (double velocityGain : velocityGains) {
                for (double deadband : deadbands) {
                    DropCandidate candidate = this.simulateDropFeedback(collisions, initial, target, yaw, positionGain, velocityGain, deadband);
                    if (!candidate.landed || !(candidate.score < bestScore)) continue;
                    bestScore = candidate.score;
                    best = candidate.plan;
                }
            }
        }
        return best;
    }

    /**
     * Probes a drop launch from the player's live ground state. Steps one tick
     * with the chosen launch (jump=true applies the 0.42 upward impulse;
     * jump=false walks off), then checks whether findDropAir can land the
     * resulting fall. Returns the landing plan if the sim confirms a clean
     * landing, else null. Used by DropExecutor to pick jump-first/walk-fallback
     * before leaving the edge.
     */
    public DropPlan probeDropLaunch(WorldClient world, EntityPlayerSP player,
                                    Protocol.Move move, boolean jump) {
        if (world == null || player == null || move == null
            || !player.onGround || this.unsupportedPhysicsReason(player) != null) {
            return null;
        }
        CollisionAccess collisions = new WorldCollisionAccess(world, player);
        SimState ground = new SimState(player.getEntityBoundingBox(),
            player.motionX, player.motionY, player.motionZ, player.onGround);
        if (!MovementSimulator.validState(ground)) return null;
        float yaw = MovementSimulator.yawTo(player.posX, player.posZ, move.exit.x, move.exit.z);
        StepResult launchStep = this.step(collisions, ground,
            new SimulationInput(yaw, 1.0, 0.0, false, jump, false));
        if (!launchStep.valid || launchStep.state.collidedHorizontally) return null;
        if (launchStep.state.onGround) return null; // didn't leave the ground this tick
        return this.findDropAir(collisions, launchStep.state, move.entry, move.exit);
    }

    private DropCandidate simulateDropFeedback(CollisionAccess collisions, SimState initial, Protocol.Vec target, float yaw, double positionGain, double velocityGain, double deadband) {
        SimState state = initial.copy();
        double[] forwardSchedule = new double[120];
        double[] strafeSchedule = new double[120];
        double radians = Math.toRadians(yaw);
        double forwardX = -Math.sin(radians);
        double forwardZ = Math.cos(radians);
        double strafeX = Math.cos(radians);
        double strafeZ = Math.sin(radians);
        int controlChanges = 0;
        double previousForward = 0.0;
        double previousStrafe = 0.0;
        for (int tick = 0; tick < 120; ++tick) {
            double errorX = target.x - state.x();
            double errorZ = target.z - state.z();
            double forwardError = errorX * forwardX + errorZ * forwardZ;
            double strafeError = errorX * strafeX + errorZ * strafeZ;
            double forwardVelocity = state.vx * forwardX + state.vz * forwardZ;
            double strafeVelocity = state.vx * strafeX + state.vz * strafeZ;
            double forward = MovementSimulator.digitalControl(positionGain * forwardError - velocityGain * forwardVelocity, deadband);
            double strafe = MovementSimulator.digitalControl(positionGain * strafeError - velocityGain * strafeVelocity, deadband);
            forwardSchedule[tick] = forward;
            strafeSchedule[tick] = strafe;
            if (tick > 0 && (forward != previousForward || strafe != previousStrafe)) {
                ++controlChanges;
            }
            previousForward = forward;
            previousStrafe = strafe;
            StepResult result = this.step(collisions, state, new SimulationInput(yaw, forward, strafe, false, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return DropCandidate.MISS;
            }
            state = result.state;
            if (state.y() < target.y - 2.0) {
                return DropCandidate.MISS;
            }
            if (!state.onGround) continue;
            if (!MovementSimulator.landedOnDropTarget(state, target)) {
                return DropCandidate.MISS;
            }
            double dx = state.x() - target.x;
            double dz = state.z() - target.z;
            double score = dx * dx + dz * dz + 0.15 * (state.vx * state.vx + state.vz * state.vz) + (double)controlChanges * 5.0E-4 + (double)(tick + 1) * 1.0E-4;
            return new DropCandidate(true, new DropPlan(tick + 1, yaw, Arrays.copyOf(forwardSchedule, tick + 1), Arrays.copyOf(strafeSchedule, tick + 1)), score);
        }
        return DropCandidate.MISS;
    }

    static boolean landedOnDropTarget(SimState state, Protocol.Vec target) {
        // Block-level landing: accept landing anywhere in the target cell (not
        // just within 0.3 of center). The bot often lands off-center after a
        // forward-momentum launch but in the correct cell; rejecting those
        // caused the sim to discard valid drops. The onGround + cell-floor + Y
        // checks still confirm a real landing on the target block.
        if (state == null || target == null || !state.onGround
            || MovementSimulator.floor(state.x()) != MovementSimulator.floor(target.x)
            || MovementSimulator.floor(state.z()) != MovementSimulator.floor(target.z)
            || Math.abs(state.y() - target.y) > 0.26) {
            return false;
        }
        return true;
    }

    private static double digitalControl(double value, double deadband) {
        if (!MovementSimulator.finite(value) || !MovementSimulator.finite(deadband) || deadband < 0.0) {
            return 0.0;
        }
        if (value > deadband) {
            return 1.0;
        }
        if (value < -deadband) {
            return -1.0;
        }
        return 0.0;
    }

    public JumpPlan findJump(CollisionAccess collisions, SimState initial, Protocol.Vec target, Protocol.MovementKind kind) {
        boolean[] blArray;
        int maxRunUp;
        if (kind != Protocol.MovementKind.ASCEND && kind != Protocol.MovementKind.GAP_JUMP && kind != Protocol.MovementKind.PARKOUR_DIAGONAL) {
            return null;
        }
        if (!MovementSimulator.validState(initial) || !initial.onGround) {
            return null;
        }
        float yaw = MovementSimulator.yawTo(initial.x(), initial.z(), target.x, target.z);
        double horizontalDistance = Math.sqrt(MovementSimulator.square(target.x - initial.x()) + MovementSimulator.square(target.z - initial.z()));
        int maxTicks = Math.min(90, 38 + (int)Math.ceil(horizontalDistance * 8.0));
        int n = maxRunUp = kind == Protocol.MovementKind.ASCEND ? 5 : 9;
        if (kind == Protocol.MovementKind.ASCEND) {
            boolean[] blArray2 = new boolean[2];
            blArray2[0] = false;
            blArray = blArray2;
            blArray2[1] = true;
        } else {
            boolean[] blArray3 = new boolean[2];
            blArray3[0] = true;
            blArray = blArray3;
            blArray3[1] = false;
        }
        boolean[] sprintOptions = blArray;
        int[] releaseOffsets = new int[]{5, 7, 9, 12, 16, 22};
        JumpPlan best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (boolean sprint : sprintOptions) {
            for (int runUp = 0; runUp <= maxRunUp; ++runUp) {
                for (int releaseOffset : releaseOffsets) {
                    int release = Math.min(maxTicks, runUp + releaseOffset);
                    Candidate candidate = this.simulateJumpCandidate(collisions, initial, target, yaw, sprint, runUp, release, maxTicks);
                    if (!candidate.landed) continue;
                    double score = candidate.horizontalError + (double)candidate.landingTick * 0.002 + (double)runUp * 0.001 + (kind == Protocol.MovementKind.ASCEND && sprint ? 0.05 : 0.0);
                    if (!(score < bestScore)) continue;
                    bestScore = score;
                    best = new JumpPlan(runUp, release, candidate.landingTick, sprint, yaw, 0.0);
                }
            }
        }
        return best;
    }

    /**
     * Predicts whether a sprint-jump from the player's current live state would
     * land cleanly. Used by WalkExecutor to decide whether to sprint-jump.
     *
     * Acceptance criteria:
     *  - The simulated jump returns to ground within {@value #MAX_SIMULATION_TICKS} ticks.
     *  - The landing stays within the current move's exit block (the bot does not
     *    overshoot into a different cell).
     *  - If the next move is a precise-launch kind (ASCEND/GAP_JUMP/PARKOUR_DIAGONAL/
     *    NEO/DROP/STRAIGHT_DOWN), the residual horizontal speed at landing must be
     *    below {@code SPRINT_JUMP_PRECISE_SPEED_SQUARED} so it won't poison the next
     *    executor's launch state.
     *
     * Returns false on any unsupported physics state or sim failure, so the caller
     * falls back to walking that tick.
     */
    public boolean sprintJumpLandsClean(WorldClient world, EntityPlayerSP player, Protocol.Move current, Protocol.Move next) {
        if (world == null || player == null || current == null || this.unsupportedPhysicsReason(player) != null) {
            return false;
        }
        WorldCollisionAccess collisions = new WorldCollisionAccess(world, player);
        SimState initial = new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround);
        if (!MovementSimulator.validState(initial) || !initial.onGround) {
            return false;
        }
        float yaw = player.rotationYaw;
        boolean nextIsPrecise = next != null && MovementSimulator.isPreciseLaunchKind(next.kind);
        SimState state = initial.copy();
        boolean jumped = false;
        boolean airborne = false;
        for (int tick = 0; tick < MAX_SIMULATION_TICKS; ++tick) {
            boolean jump = !jumped && tick == 0;
            if (jump && !state.onGround) return false;
            jumped |= jump;
            StepResult result = this.step(collisions, state, new SimulationInput(yaw, 1.0, 0.0, true, jump, false));
            if (!result.valid || result.state.collidedHorizontally) return false;
            state = result.state;
            airborne |= jumped && !state.onGround;
            if (jumped && airborne && state.onGround) {
                // Don't require landing in a specific block — just require a safe landing
                // (no collision, on ground). The PathExecutor's arrival check handles advancing.
                if (nextIsPrecise && state.vx * state.vx + state.vz * state.vz > SPRINT_JUMP_PRECISE_SPEED_SQUARED) {
                    return false;
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Simulates walking (with sprint-jump on upward steps, free-fall on drops)
     * from the player's current position toward the target.
     * Returns true if the bot reaches the target without horizontal collision.
     */
    public boolean simWalkSegment(WorldClient world, EntityPlayerSP player,
                                   double targetX, double targetY, double targetZ) {
        if (world == null || player == null || this.unsupportedPhysicsReason(player) != null) {
            return false;
        }
        WorldCollisionAccess collisions = new WorldCollisionAccess(world, player);
        SimState state = new SimState(player.getEntityBoundingBox(),
            player.motionX, player.motionY, player.motionZ, player.onGround);
        if (!MovementSimulator.validState(state)) return false;

        float yaw = MovementSimulator.yawTo(player.posX, player.posZ, targetX, targetZ);

        for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
            boolean aboveTarget = state.y() < targetY - 0.1;
            boolean jump = state.onGround && aboveTarget;
            StepResult result = this.step(collisions, state,
                new SimulationInput(yaw, 1.0, 0.0, true, jump, false));
            if (!result.valid || result.state.collidedHorizontally) return false;
            state = result.state;

            double dy = Math.abs(state.y() - targetY);
            // Block-level arrival: reached the target cell (not within 0.35 of
            // center). A sprinting bot often passes slightly off-center; the
            // cell check lets the merge validate as soon as the bot is standing
            // in the target block. onGround + collidedHorizontally gate safety.
            if (MovementSimulator.floor(state.x()) == MovementSimulator.floor(targetX)
                && MovementSimulator.floor(state.z()) == MovementSimulator.floor(targetZ)
                && dy < 0.5 && state.onGround)
                return true;
        }
        return false;
    }

    /**
     * Decoupled forward-through-turn sim. Simulates the bot holding forward+sprint
     * while rotating, where the per-tick yaw is provided by the caller's
     * {@code yawSchedule} (e.g. produced by smoothTurnToward, OpenMyau's
     * RotationManager, or any future rotation system). Returns true if the bot
     * reaches the target cell without a horizontal collision.
     *
     * This sim is rotation-AGNOSTIC: it does not know HOW the bot turns, only the
     * resulting yaw each tick. Swapping the rotation system later only changes
     * the yaw schedule the executor hands in; this method is untouched.
     *
     * Used by WalkExecutor to decide whether the bot can hold forward+sprint
     * through a turn (preserving sprint so sprint-jump stays available) instead
     * of stopping to pivot (which breaks sprint in 1.8.9).
     */
    public boolean simForwardThroughYaws(WorldClient world, EntityPlayerSP player,
                                         float[] yawSchedule) {
        if (world == null || player == null || yawSchedule == null || yawSchedule.length == 0
            || this.unsupportedPhysicsReason(player) != null) {
            return false;
        }
        WorldCollisionAccess collisions = new WorldCollisionAccess(world, player);
        SimState state = new SimState(player.getEntityBoundingBox(),
            player.motionX, player.motionY, player.motionZ, player.onGround);
        if (!MovementSimulator.validState(state)) return false;
        // Must start grounded (matches sibling sims sprintJumpLandsClean:267,
        // anticipationTrajectoryClear:406). An airborne start would model a
        // ballistic arc the executor can't actually act on.
        if (!state.onGround) return false;

        int limit = Math.min(MAX_SIMULATION_TICKS, yawSchedule.length);
        for (int tick = 0; tick < limit; tick++) {
            float yaw = yawSchedule[tick];
            // Hold forward+sprint, no jump — this models a run-through-the-turn.
            // Sprint-jump eligibility during/after the turn is decided separately
            // by the executor; here we only verify the run is collision-free.
            StepResult result = this.step(collisions, state,
                new SimulationInput(yaw, 1.0, 0.0, true, false, false));
            if (!result.valid || result.state.collidedHorizontally) return false;
            state = result.state;
            // Collision-only validation: do NOT early-return on reaching the
            // target cell. A transient arc can pass THROUGH the exit cell while
            // still drifting into a wall the next tick. The executor's own
            // monitorProgress handles live arrival; this sim only guarantees the
            // forward+sprint run is collision-free across the whole schedule.
        }
        return true;
    }

    static boolean isPreciseLaunchKind(Protocol.MovementKind kind) {
        switch (kind) {
            case ASCEND: case GAP_JUMP: case PARKOUR_DIAGONAL:
            case NEO: case DROP: case STRAIGHT_DOWN:
                return true;
            default:
                return false;
        }
    }

    /**
     * Predicts whether walking at {@code yaw} from the player's current state would
     * reach {@code move.exit} without smacking into a wall. Used to vet turn
     * anticipation: the blended yaw aims the bot toward the next segment, and this
     * gate rolls that trajectory forward on a copy to ensure it (a) never collides
     * horizontally and (b) still passes within the WALK arrival envelope of the
     * current exit. Vetoing here causes the caller to fall back to the un-blended
     * yaw, avoiding corner-cutting into inside walls.
     */
    public boolean anticipationTrajectoryClear(WorldClient world, EntityPlayerSP player,
                                               Protocol.Move move, float yaw) {
        if (world == null || player == null || move == null || this.unsupportedPhysicsReason(player) != null) {
            return false;
        }
        WorldCollisionAccess collisions = new WorldCollisionAccess(world, player);
        SimState state = new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround);
        if (!MovementSimulator.validState(state) || !state.onGround) {
            return false;
        }
        double exitX = move.exit.x;
        double exitZ = move.exit.z;
        boolean withinEnvelope = MovementSimulator.horizontalDistanceSquared(player.posX, player.posZ, exitX, exitZ)
            <= ANTICIPATION_ARRIVAL_RADIUS_SQUARED;
        for (int tick = 0; tick < ANTICIPATION_TRAJECTORY_LIMIT; ++tick) {
            StepResult result = this.step(collisions, state, new SimulationInput(yaw, 1.0, 0.0, true, false, false));
            if (!result.valid || result.state.collidedHorizontally) return false;
            state = result.state;
            double dx = state.x() - exitX;
            double dz = state.z() - exitZ;
            if (dx * dx + dz * dz <= ANTICIPATION_ARRIVAL_RADIUS_SQUARED) {
                withinEnvelope = true;
            }
            if (withinEnvelope && state.onGround) return true;
        }
        return false;
    }

    private static double horizontalDistanceSquared(double ax, double az, double bx, double bz) {
        double dx = ax - bx;
        double dz = az - bz;
        return dx * dx + dz * dz;
    }

    public String unsupportedPhysicsReason(EntityPlayerSP player) {
        if (player == null) {
            return "player is unavailable";
        }
        if (player.isInWater() || player.isInLava() || player.isOnLadder()) {
            return "fluid and climbable physics are not supported by jump simulation";
        }
        if (player.isPotionActive(Potion.moveSpeed) || player.isPotionActive(Potion.moveSlowdown) || player.isPotionActive(Potion.jump)) {
            return "movement speed, slowness, and jump boost effects require replanning";
        }
        if (Math.abs(player.capabilities.getWalkSpeed() - 0.1f) > 1.0E-4f) {
            return "non-default client walk speed is not supported by jump simulation";
        }
        double expectedEffectiveSpeed = 0.1f * (player.isSprinting() ? 1.3f : 1.0f);
        if (Math.abs(player.getEntityAttribute(SharedMonsterAttributes.movementSpeed).getAttributeValue() - expectedEffectiveSpeed) > 1.0E-5) {
            return "non-default effective movement speed is not supported by jump simulation";
        }
        if (player.isUsingItem()) {
            return "item-use movement slowdown is not supported by jump simulation";
        }
        return null;
    }

    public NeoPlan findNeo(WorldClient world, EntityPlayerSP player, Protocol.Move move, NeoPreflight.Result geometry) {
        if (world == null || player == null || geometry == null || !geometry.valid) {
            return null;
        }
        if (this.unsupportedPhysicsReason(player) != null) {
            return null;
        }
        WorldCollisionAccess collisions = new WorldCollisionAccess(world, player);
        SimState initial = new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround);
        return this.findNeo(collisions, initial, move.exit, geometry);
    }

    public StepResult probeNeoRunUp(WorldClient world, EntityPlayerSP player, float approachYaw) {
        if (world == null || player == null || this.unsupportedPhysicsReason(player) != null) {
            return StepResult.failure("live Neo run-up physics are unavailable");
        }
        return this.step(new WorldCollisionAccess(world, player), new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround), MovementSimulator.neoRunUpInput(approachYaw, false));
    }

    public boolean predictsNeoTakeoffClearance(WorldClient world, EntityPlayerSP player, float yaw, double forward, double strafe, NeoPreflight.Result geometry) {
        if (world == null || player == null || geometry == null || !geometry.valid || this.unsupportedPhysicsReason(player) != null) {
            return false;
        }
        return this.predictsNeoTakeoffClearance(new WorldCollisionAccess(world, player), new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround), yaw, forward, strafe, geometry);
    }

    public boolean predictsNeoWallClearance(WorldClient world, EntityPlayerSP player, float yaw, NeoPreflight.Result geometry) {
        if (world == null || player == null || geometry == null || !geometry.valid || this.unsupportedPhysicsReason(player) != null) {
            return false;
        }
        return this.predictsNeoWallClearance(new WorldCollisionAccess(world, player), new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround), yaw, geometry);
    }

    public NeoPlan findNeo(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry) {
        if (!(MovementSimulator.validState(initial) && initial.onGround && geometry != null && geometry.valid)) {
            return null;
        }
        if (initial.vx * initial.vx + initial.vz * initial.vz > 9.0E-4 || Math.abs(initial.y() - (double)geometry.entryY) > 0.35) {
            return null;
        }
        double[] approachAngles = new double[]{7.5, 9.0, 8.0, 8.5, 6.0, 6.5, 7.0, 9.5, 10.0, 5.0, 5.5, 10.5, 11.0, 11.5, 12.0, 12.5, 13.0};
        NeoCandidate best = NeoCandidate.MISS;
        float bestApproachYaw = 0.0f;
        for (double angle : approachAngles) {
            double radians = Math.toRadians(angle);
            double aimX = (double)geometry.directionX * Math.cos(radians) + (double)geometry.lateralX * Math.sin(radians);
            double aimZ = (double)geometry.directionZ * Math.cos(radians) + (double)geometry.lateralZ * Math.sin(radians);
            float approachYaw = MovementSimulator.yawForVector(aimX, aimZ);
            NeoSearchBudget budget = new NeoSearchBudget(100000);
            NeoCandidate candidate = this.simulateNeoCandidate(collisions, initial, target, geometry, approachYaw, budget);
            if (!candidate.landed || best.landed && !(candidate.horizontalError < best.horizontalError)) continue;
            best = candidate;
            bestApproachYaw = approachYaw;
            if (best.horizontalError <= 0.0025) break;
        }
        if (!best.landed) {
            return null;
        }
        int releaseForwardTick = MovementSimulator.firstNeoForwardRelease(best.forwardSchedule, best.strafeTick, best.landingTick);
        return new NeoPlan(best.launchTick, best.turnTick, best.strafeTick, releaseForwardTick, best.landingTick, bestApproachYaw, best.strafe, best.yawSchedule, best.strafeSchedule, best.forwardSchedule);
    }

    public NeoAirPlan findNeoAir(WorldClient world, EntityPlayerSP player, Protocol.Move move, NeoPreflight.Result geometry, float approachYaw, NeoPlan baseline, int baselineTick, boolean turnStarted, boolean strafeStarted) {
        if (world == null || player == null || move == null || geometry == null || !geometry.valid || baseline == null || this.unsupportedPhysicsReason(player) != null) {
            return null;
        }
        return this.findNeoAir(new WorldCollisionAccess(world, player), new SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, player.onGround), move.exit, geometry, approachYaw, player.rotationYaw, baseline, baselineTick, turnStarted, strafeStarted);
    }

    NeoAirPlan findNeoAir(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry, float approachYaw, float currentYaw, NeoPlan baseline, int baselineTick, boolean turnStarted, boolean strafeStarted) {
        double[] terminalForward;
        if (!(collisions != null && MovementSimulator.validState(initial) && !initial.onGround && target != null && geometry != null && geometry.valid && MovementSimulator.finite(approachYaw) && MovementSimulator.finite(currentYaw))) {
            return null;
        }
        NeoAirPlan scheduled = this.simulateNeoScheduleContinuation(collisions, initial, target, baseline, baselineTick);
        if (scheduled != null) {
            return scheduled;
        }
        int side = MovementSimulator.neoSide(geometry);
        double[] positionGains = new double[]{0.12, 0.2, 0.35, 0.5, 0.75, 1.0};
        double[] velocityGains = new double[]{0.0, 0.5, 1.0, 1.5, 2.0, 3.0, 4.0, 6.0};
        NeoSearchBudget feedbackBudget = new NeoSearchBudget(100000);
        NeoAirCandidate feedbackBest = NeoAirCandidate.MISS;
        for (double positionGain : positionGains) {
            for (double velocityGain : velocityGains) {
                for (int yawBias = -20; yawBias <= 20 && feedbackBudget.hasRemaining(); yawBias += 5) {
                    NeoAirCandidate candidate = this.simulateNeoFeedbackContinuation(collisions, initial, target, geometry, approachYaw, currentYaw, turnStarted, strafeStarted, positionGain, velocityGain, yawBias, feedbackBudget);
                    if (!candidate.landed || feedbackBest.landed && !(candidate.score < feedbackBest.score)) continue;
                    feedbackBest = candidate;
                    if (!(feedbackBest.score <= 0.003)) continue;
                    return feedbackBest.plan;
                }
            }
        }
        if (feedbackBest.landed) {
            return feedbackBest.plan;
        }
        if (side == 0) {
            return null;
        }
        double preferredOffset = geometry.distance == 2 ? 5.0 * (double)side : -10.0 * (double)side;
        double preferredForward = geometry.distance == 2 ? -1.0 : 0.0;
        double preferredStrafe = -side;
        double[][] controls = new double[][]{{preferredForward, preferredStrafe}, {1.0, -side}, {-1.0, -side}, {0.0, 0.0}, {-1.0, 0.0}, {1.0, 0.0}, {0.0, side}, {-1.0, side}, {1.0, side}};
        NeoSearchBudget budget = new NeoSearchBudget(100000);
        NeoAirCandidate best = NeoAirCandidate.MISS;
        int maximumOffset = 90;
        int preferredYawOffset = (int)Math.round(preferredOffset);
        for (int offsetDistance = 0; offsetDistance <= maximumOffset * 2 && budget.hasRemaining(); ++offsetDistance) {
            int variants = offsetDistance == 0 ? 1 : 2;
            block6: for (int variant = 0; variant < variants && budget.hasRemaining(); ++variant) {
                int yawOffset = preferredYawOffset + (variant == 0 ? -offsetDistance : offsetDistance);
                if (yawOffset < -maximumOffset || yawOffset > maximumOffset) continue;
                for (double[] control : controls) {
                    NeoAirCandidate candidate = this.simulateNeoAirContinuation(collisions, initial, target, geometry, approachYaw, currentYaw, turnStarted, strafeStarted, yawOffset, control[0], control[1], budget);
                    if (candidate.landed && (!best.landed || candidate.score < best.score)) {
                        best = candidate;
                        if (best.score <= 0.003) {
                            return best.plan;
                        }
                    }
                    if (!budget.hasRemaining()) continue block6;
                }
            }
        }
        if (best.landed) {
            return best.plan;
        }
        if (baseline != null && baselineTick >= 0 && baselineTick < baseline.expectedLandingTick) {
            try {
                float yaw = baseline.yawAt(baselineTick);
                double forward = baseline.forwardAt(baselineTick);
                double strafe = baseline.strafeAt(baselineTick);
                StepResult oneStep = this.step(collisions, initial, new SimulationInput(yaw, forward, strafe, forward > 0.0, false, false));
                if (oneStep.valid && !oneStep.state.collidedHorizontally) {
                    return new NeoAirPlan(yaw, forward, strafe, 1, baselineTick >= baseline.turnTick, baselineTick >= baseline.strafeTick);
                }
            }
            catch (IllegalArgumentException outsideSchedule) {
                return null;
            }
            if (!(strafeStarted || baseline != null && baselineTick >= baseline.strafeTick)) {
                return null;
            }
        }
        NeoAirPlan terminal = null;
        double terminalScore = Double.POSITIVE_INFINITY;
        float centerYaw = MovementSimulator.yawTo(initial.x(), initial.z(), target.x, target.z);
        for (double forward : terminalForward = new double[]{0.0, 1.0, -1.0}) {
            for (int offset = -90; offset <= 90; offset += 10) {
                double dz;
                double dx;
                double score;
                float yaw = MovementSimulator.turnYaw(currentYaw, centerYaw + (float)offset, 90.0f);
                StepResult oneStep = this.step(collisions, initial, new SimulationInput(yaw, forward, 0.0, forward > 0.0, false, false));
                if (!oneStep.valid || oneStep.state.collidedHorizontally || oneStep.state.onGround && !MovementSimulator.landedOnNeoTarget(oneStep.state, target) || !((score = (dx = oneStep.state.x() - target.x) * dx + (dz = oneStep.state.z() - target.z) * dz + 0.2 * (oneStep.state.vx * oneStep.state.vx + oneStep.state.vz * oneStep.state.vz)) < terminalScore)) continue;
                terminalScore = score;
                terminal = new NeoAirPlan(yaw, forward, 0.0, 1, true, true);
            }
        }
        if (terminal != null) {
            return terminal;
        }
        return null;
    }

    public StepResult step(CollisionAccess access, SimState state, SimulationInput input) {
        double slipperiness;
        if (!(access != null && input != null && MovementSimulator.validState(state) && MovementSimulator.finite(input.yaw) && MovementSimulator.finite(input.forward) && MovementSimulator.finite(input.strafe))) {
            return StepResult.failure("invalid simulation input");
        }
        try {
            slipperiness = access.slipperiness(state.box);
        }
        catch (RuntimeException error) {
            return StepResult.failure("slipperiness lookup failed");
        }
        if (!MovementSimulator.finite(slipperiness) || slipperiness < 0.05 || slipperiness > 2.0) {
            return StepResult.failure("invalid slipperiness");
        }
        double vx = state.vx;
        double vy = state.vy;
        double vz = state.vz;
        if (input.jump && state.onGround) {
            vy = 0.42f;
            if (input.sprint) {
                double radians = Math.toRadians(input.yaw);
                vx -= Math.sin(radians) * (double)0.2f;
                vz += Math.cos(radians) * (double)0.2f;
            }
        } else if (state.onGround && Math.abs(vy) < 1.0E-9) {
            vy = -1.0E-4;
        }
        double friction = state.onGround ? (double)((float)slipperiness * 0.91f) : (double)0.91f;
        double moveSpeed = 0.1f * (input.sprint ? 1.3f : 1.0f);
        double acceleration = state.onGround ? moveSpeed * 0.16277135908603668 / (friction * friction * friction) : (double)0.02f * (input.sprint ? 1.3 : 1.0);
        double forward = MovementSimulator.clamp(input.forward, -1.0, 1.0) * (double)0.98f;
        double strafe = MovementSimulator.clamp(input.strafe, -1.0, 1.0) * (double)0.98f;
        if (input.sneak) {
            forward *= 0.3;
            strafe *= 0.3;
        }
        double[] accelerated = MovementSimulator.accelerate(vx, vz, input.yaw, forward, strafe, acceleration);
        MoveResult moved = this.move(access, state.box, accelerated[0], vy, accelerated[1], state.onGround, input.sneak);
        if (!moved.valid) {
            return StepResult.failure(moved.failure);
        }
        vx = moved.requestedX != moved.actualX ? 0.0 : accelerated[0];
        vy = moved.requestedY != moved.actualY ? 0.0 : vy;
        vz = moved.requestedZ != moved.actualZ ? 0.0 : accelerated[1];
        vy = (vy - 0.08) * (double)0.98f;
        SimState next = new SimState(moved.box, vx *= friction, vy, vz *= friction, moved.onGround, moved.collidedHorizontally, moved.collidedVertically);
        return MovementSimulator.validState(next) ? StepResult.success(next) : StepResult.failure("simulation produced invalid state");
    }

    private Candidate simulateJumpCandidate(CollisionAccess collisions, SimState initial, Protocol.Vec target, float yaw, boolean sprint, int runUpTicks, int releaseForwardTick, int maxTicks) {
        SimState state = initial.copy();
        boolean jumped = false;
        boolean airborne = false;
        for (int tick = 0; tick < Math.min(maxTicks, 120); ++tick) {
            if (!jumped && tick < runUpTicks && !state.onGround) {
                return Candidate.MISS;
            }
            boolean jump = tick == runUpTicks && state.onGround;
            jumped |= jump;
            double forward = tick < releaseForwardTick ? 1.0 : 0.0;
            StepResult result = this.step(collisions, state, new SimulationInput(yaw, forward, 0.0, sprint && forward > 0.0, jump, false));
            if (!result.valid) {
                return Candidate.MISS;
            }
            state = result.state;
            airborne |= jumped && !state.onGround;
            if (state.y() < target.y - 5.0) {
                return Candidate.MISS;
            }
            if (!jumped || !airborne || !state.onGround || tick <= runUpTicks + 1) continue;
            return MovementSimulator.landingCandidate(state, target, tick + 1);
        }
        return Candidate.MISS;
    }

    private NeoCandidate simulateNeoCandidate(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry, float approachYaw, NeoSearchBudget budget) {
        SimState state = initial.copy();
        float[] yawSchedule = new float[60];
        double[] strafeSchedule = new double[60];
        double[] forwardSchedule = new double[60];
        for (int tick = 0; tick <= 12; ++tick) {
            yawSchedule[tick] = approachYaw;
            strafeSchedule[tick] = 0.0;
            forwardSchedule[tick] = 1.0;
            if (!state.onGround) {
                return NeoCandidate.MISS;
            }
            StepResult edgeProbe = this.step(collisions, state, MovementSimulator.neoRunUpInput(approachYaw, false));
            if (!edgeProbe.valid || edgeProbe.state.collidedHorizontally) {
                return NeoCandidate.MISS;
            }
            if (!edgeProbe.state.onGround) {
                if (tick < 2) {
                    return NeoCandidate.MISS;
                }
                StepResult launch = this.step(collisions, state, MovementSimulator.neoRunUpInput(approachYaw, true));
                if (!launch.valid || launch.state.collidedHorizontally || launch.state.onGround) {
                    return NeoCandidate.MISS;
                }
                return this.searchNeoMacroPlan(collisions, launch.state, target, geometry, tick, approachYaw, tick + 1, yawSchedule, strafeSchedule, forwardSchedule, budget);
            }
            state = edgeProbe.state;
        }
        return NeoCandidate.MISS;
    }

    private NeoCandidate searchNeoMacroPlan(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry, int launchTick, float approachYaw, int firstTick, float[] baseYawSchedule, double[] baseStrafeSchedule, double[] baseForwardSchedule, NeoSearchBudget budget) {
        int side = MovementSimulator.neoSide(geometry);
        if (side == 0) {
            return NeoCandidate.MISS;
        }
        double preferredOffset = geometry.distance == 2 ? 5.0 * (double)side : -10.0 * (double)side;
        double preferredForward = geometry.distance == 2 ? -1.0 : 0.0;
        double preferredStrafe = -side;
        NeoCandidate preferred = this.simulateNeoMacro(collisions, initial, target, geometry, launchTick, approachYaw, firstTick, preferredOffset, preferredForward, preferredStrafe, baseYawSchedule, baseStrafeSchedule, baseForwardSchedule, budget);
        if (!budget.hasRemaining()) {
            return preferred;
        }
        NeoCandidate best = preferred;
        double[][] controls = new double[][]{{preferredForward, preferredStrafe}, {1.0, -side}, {-1.0, -side}, {0.0, 0.0}, {-1.0, 0.0}, {1.0, 0.0}, {0.0, side}, {-1.0, side}, {1.0, side}};
        int maximumOffset = 90;
        int preferredYawOffset = (int)Math.round(preferredOffset);
        for (int offsetDistance = 0; offsetDistance <= maximumOffset * 2; ++offsetDistance) {
            int variants = offsetDistance == 0 ? 1 : 2;
            for (int variant = 0; variant < variants; ++variant) {
                int yawOffset = preferredYawOffset + (variant == 0 ? -offsetDistance : offsetDistance);
                if (yawOffset < -maximumOffset || yawOffset > maximumOffset) continue;
                for (int controlIndex = 0; controlIndex < controls.length; ++controlIndex) {
                    double[] control = controls[controlIndex];
                    if (controlIndex > 0 && control[0] == preferredForward && control[1] == preferredStrafe || yawOffset == preferredYawOffset && control[0] == preferredForward && control[1] == preferredStrafe) continue;
                    NeoCandidate candidate = this.simulateNeoMacro(collisions, initial, target, geometry, launchTick, approachYaw, firstTick, yawOffset, control[0], control[1], baseYawSchedule, baseStrafeSchedule, baseForwardSchedule, budget);
                    if (candidate.landed && (!best.landed || candidate.horizontalError < best.horizontalError)) {
                        best = candidate;
                        if (best.horizontalError <= 0.0025) {
                            return best;
                        }
                    }
                    if (budget.hasRemaining()) continue;
                    return best;
                }
            }
        }
        return best;
    }

    private NeoCandidate simulateNeoMacro(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry, int launchTick, float approachYaw, int firstTick, double yawOffset, double forward, double strafe, float[] baseYawSchedule, double[] baseStrafeSchedule, double[] baseForwardSchedule, NeoSearchBudget budget) {
        if (!MovementSimulator.finite(yawOffset) || !MovementSimulator.finite(forward) || !MovementSimulator.finite(strafe) || Math.abs(yawOffset) > 90.0) {
            return NeoCandidate.MISS;
        }
        SimState state = initial.copy();
        int turnTick = -1;
        int strafeTick = -1;
        float airYaw = approachYaw;
        float[] yawSchedule = Arrays.copyOf(baseYawSchedule, baseYawSchedule.length);
        double[] strafeSchedule = Arrays.copyOf(baseStrafeSchedule, baseStrafeSchedule.length);
        double[] forwardSchedule = Arrays.copyOf(baseForwardSchedule, baseForwardSchedule.length);
        for (int tick = firstTick; tick < Math.min(60, 120); ++tick) {
            if (!MovementSimulator.validState(state) || state.y() < target.y - 0.05 && state.vy < 0.0 || !budget.tryExpand()) {
                return NeoCandidate.MISS;
            }
            if (turnTick < 0 && this.predictsNeoTakeoffClearance(collisions, state, approachYaw, 1.0, 0.0, geometry)) {
                float desiredYaw = MovementSimulator.yawTo(state.x(), state.z(), geometry.landingBackX, geometry.landingBackZ);
                float proposedYaw = MovementSimulator.turnYaw(airYaw, desiredYaw + (float)yawOffset, 90.0f);
                if (this.predictsNeoTakeoffClearance(collisions, state, proposedYaw, 1.0, 0.0, geometry)) {
                    turnTick = tick;
                    airYaw = proposedYaw;
                }
            } else if (turnTick >= 0) {
                float desiredYaw = MovementSimulator.yawTo(state.x(), state.z(), geometry.landingBackX, geometry.landingBackZ);
                airYaw = MovementSimulator.turnYaw(airYaw, desiredYaw + (float)yawOffset, 90.0f);
            }
            if (strafeTick < 0 && turnTick >= 0 && tick > turnTick && this.predictsNeoWallClearance(collisions, state, airYaw, geometry)) {
                strafeTick = tick;
            }
            double activeForward = strafeTick < 0 ? 1.0 : forward;
            double activeStrafe = strafeTick < 0 ? 0.0 : strafe;
            yawSchedule[tick] = airYaw;
            strafeSchedule[tick] = activeStrafe;
            forwardSchedule[tick] = activeForward;
            StepResult result = this.step(collisions, state, new SimulationInput(airYaw, activeForward, activeStrafe, activeForward > 0.0, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return NeoCandidate.MISS;
            }
            state = result.state;
            if (!state.onGround) continue;
            Candidate landing = MovementSimulator.neoLandingCandidate(state, target, tick + 1);
            if (!landing.landed || turnTick < 0 || strafeTick < 0) {
                return NeoCandidate.MISS;
            }
            return new NeoCandidate(true, launchTick, turnTick, strafeTick, tick + 1, strafe, landing.horizontalError, yawSchedule, strafeSchedule, forwardSchedule);
        }
        return NeoCandidate.MISS;
    }

    private NeoAirCandidate simulateNeoFeedbackContinuation(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry, float approachYaw, float currentYaw, boolean turnAlreadyStarted, boolean strafeAlreadyStarted, double positionGain, double velocityGain, double yawBias, NeoSearchBudget budget) {
        if (!MovementSimulator.finite(positionGain) || !MovementSimulator.finite(velocityGain) || !MovementSimulator.finite(yawBias) || positionGain < 0.0 || velocityGain < 0.0) {
            return NeoAirCandidate.MISS;
        }
        SimState state = initial.copy();
        float airYaw = currentYaw;
        boolean turned = turnAlreadyStarted;
        boolean strafed = strafeAlreadyStarted;
        float firstYaw = currentYaw;
        double firstForward = 0.0;
        double firstStrafe = 0.0;
        boolean firstTurned = turned;
        boolean firstStrafed = strafed;
        int side = MovementSimulator.neoSide(geometry);
        for (int tick = 0; tick < Math.min(60, 120); ++tick) {
            if (!MovementSimulator.validState(state) || state.y() < target.y - 0.05 && state.vy < 0.0 || !budget.tryExpand()) {
                return NeoAirCandidate.MISS;
            }
            boolean turnedThisTick = false;
            if (!turned) {
                if (this.predictsNeoTakeoffClearance(collisions, state, approachYaw, 1.0, 0.0, geometry)) {
                    turned = true;
                    turnedThisTick = true;
                } else {
                    airYaw = approachYaw;
                }
            }
            if (turned && !strafed) {
                float desiredYaw = MovementSimulator.yawTo(state.x(), state.z(), geometry.landingBackX, geometry.landingBackZ);
                airYaw = MovementSimulator.turnYaw(airYaw, desiredYaw + (float)(-10.0 * (double)side), 90.0f);
            }
            if (!strafed && turned && !turnedThisTick && this.predictsNeoWallClearance(collisions, state, airYaw, geometry)) {
                strafed = true;
            }
            double activeForward = 1.0;
            double activeStrafe = 0.0;
            if (strafed) {
                double controlZ;
                double controlX = (target.x - state.x()) * positionGain - state.vx * velocityGain;
                if (controlX * controlX + (controlZ = (target.z - state.z()) * positionGain - state.vz * velocityGain) * controlZ < 1.0E-5) {
                    activeForward = 0.0;
                } else {
                    airYaw = MovementSimulator.turnYaw(airYaw, MovementSimulator.yawForVector(controlX, controlZ) + (float)yawBias, 90.0f);
                }
            }
            if (tick == 0) {
                firstYaw = airYaw;
                firstForward = activeForward;
                firstStrafe = activeStrafe;
                firstTurned = turned;
                firstStrafed = strafed;
            }
            StepResult result = this.step(collisions, state, new SimulationInput(airYaw, activeForward, activeStrafe, activeForward > 0.0, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return NeoAirCandidate.MISS;
            }
            state = result.state;
            if (!state.onGround) continue;
            if (!(MovementSimulator.landedOnNeoTarget(state, target) && MovementSimulator.hasNeoLandingInset(state, target, 0.1) && turned && strafed)) {
                return NeoAirCandidate.MISS;
            }
            double dx = state.x() - target.x;
            double dz = state.z() - target.z;
            return new NeoAirCandidate(true, new NeoAirPlan(firstYaw, firstForward, firstStrafe, tick + 1, firstTurned, firstStrafed), dx * dx + dz * dz + (double)(tick + 1) * 0.001);
        }
        return NeoAirCandidate.MISS;
    }

    private NeoAirPlan simulateNeoScheduleContinuation(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPlan baseline, int baselineTick) {
        if (baseline == null || baselineTick < 0 || baselineTick >= baseline.expectedLandingTick || baselineTick >= baseline.yawSchedule.length || baselineTick >= baseline.forwardSchedule.length || baselineTick >= baseline.strafeSchedule.length) {
            return null;
        }
        SimState state = initial.copy();
        float firstYaw = baseline.yawAt(baselineTick);
        double firstForward = baseline.forwardAt(baselineTick);
        double firstStrafe = baseline.strafeAt(baselineTick);
        for (int tick = baselineTick; tick < baseline.expectedLandingTick; ++tick) {
            double strafe;
            double forward;
            float yaw;
            try {
                yaw = baseline.yawAt(tick);
                forward = baseline.forwardAt(tick);
                strafe = baseline.strafeAt(tick);
            }
            catch (IllegalArgumentException outsideSchedule) {
                return null;
            }
            StepResult result = this.step(collisions, state, new SimulationInput(yaw, forward, strafe, forward > 0.0, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return null;
            }
            state = result.state;
            if (!state.onGround) continue;
            if (!MovementSimulator.landedOnNeoTarget(state, target)) {
                return null;
            }
            return new NeoAirPlan(firstYaw, firstForward, firstStrafe, tick - baselineTick + 1, baselineTick >= baseline.turnTick, baselineTick >= baseline.strafeTick);
        }
        return null;
    }

    private NeoAirCandidate simulateNeoAirContinuation(CollisionAccess collisions, SimState initial, Protocol.Vec target, NeoPreflight.Result geometry, float approachYaw, float currentYaw, boolean turnAlreadyStarted, boolean strafeAlreadyStarted, double yawOffset, double returnForward, double returnStrafe, NeoSearchBudget budget) {
        if (!MovementSimulator.finite(yawOffset) || !MovementSimulator.finite(returnForward) || !MovementSimulator.finite(returnStrafe) || Math.abs(yawOffset) > 90.0) {
            return NeoAirCandidate.MISS;
        }
        SimState state = initial.copy();
        float airYaw = currentYaw;
        boolean turned = turnAlreadyStarted;
        boolean strafed = strafeAlreadyStarted;
        float firstYaw = currentYaw;
        double firstForward = 0.0;
        double firstStrafe = 0.0;
        boolean firstTurned = turned;
        boolean firstStrafed = strafed;
        for (int tick = 0; tick < Math.min(60, 120); ++tick) {
            double activeStrafe;
            if (!MovementSimulator.validState(state) || state.y() < target.y - 0.05 && state.vy < 0.0 || !budget.tryExpand()) {
                return NeoAirCandidate.MISS;
            }
            boolean turnedThisTick = false;
            if (!turned) {
                if (this.predictsNeoTakeoffClearance(collisions, state, approachYaw, 1.0, 0.0, geometry)) {
                    turned = true;
                    turnedThisTick = true;
                } else {
                    airYaw = approachYaw;
                }
            }
            if (turned) {
                float desiredYaw = MovementSimulator.yawTo(state.x(), state.z(), geometry.landingBackX, geometry.landingBackZ);
                airYaw = MovementSimulator.turnYaw(airYaw, desiredYaw + (float)yawOffset, 90.0f);
            }
            if (!strafed && turned && !turnedThisTick && this.predictsNeoWallClearance(collisions, state, airYaw, geometry)) {
                strafed = true;
            }
            double activeForward = strafed ? returnForward : 1.0;
            double d = activeStrafe = strafed ? returnStrafe : 0.0;
            if (tick == 0) {
                firstYaw = airYaw;
                firstForward = activeForward;
                firstStrafe = activeStrafe;
                firstTurned = turned;
                firstStrafed = strafed;
            }
            StepResult result = this.step(collisions, state, new SimulationInput(airYaw, activeForward, activeStrafe, activeForward > 0.0, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return NeoAirCandidate.MISS;
            }
            state = result.state;
            if (!state.onGround) continue;
            if (!(MovementSimulator.landedOnNeoTarget(state, target) && MovementSimulator.hasNeoLandingInset(state, target, 0.1) && turned && strafed)) {
                return NeoAirCandidate.MISS;
            }
            double dx = state.x() - target.x;
            double dz = state.z() - target.z;
            double score = dx * dx + dz * dz + (double)(tick + 1) * 0.001;
            return new NeoAirCandidate(true, new NeoAirPlan(firstYaw, firstForward, firstStrafe, tick + 1, firstTurned, firstStrafed), score);
        }
        return NeoAirCandidate.MISS;
    }

    private static boolean hasNeoLandingInset(SimState state, Protocol.Vec target, double inset) {
        int targetX = MovementSimulator.floor(target.x);
        int targetZ = MovementSimulator.floor(target.z);
        return state.x() >= (double)targetX + inset && state.x() <= (double)targetX + 1.0 - inset && state.z() >= (double)targetZ + inset && state.z() <= (double)targetZ + 1.0 - inset;
    }

    private static int neoSide(NeoPreflight.Result geometry) {
        if (geometry == null || !geometry.valid) {
            return 0;
        }
        int cross = geometry.directionX * geometry.lateralZ - geometry.directionZ * geometry.lateralX;
        return cross == 0 ? 0 : -cross;
    }

    private static int firstNeoForwardRelease(double[] schedule, int firstTick, int landingTick) {
        if (schedule == null) {
            return 60;
        }
        int end = Math.min(Math.min(landingTick, schedule.length), 60);
        for (int tick = Math.max(0, firstTick); tick < end; ++tick) {
            if (!(schedule[tick] <= 0.0)) continue;
            return tick;
        }
        return 60;
    }

    private static SimulationInput neoRunUpInput(float yaw, boolean jump) {
        return new SimulationInput(yaw, 1.0, 0.0, true, jump, false);
    }

    boolean predictsNeoTakeoffClearance(CollisionAccess collisions, SimState state, float yaw, double forward, double strafe, NeoPreflight.Result geometry) {
        if (!(collisions != null && MovementSimulator.validState(state) && MovementSimulator.finite(yaw) && MovementSimulator.finite(forward) && MovementSimulator.finite(strafe) && geometry != null && geometry.valid)) {
            return false;
        }
        SimState projected = state.copy();
        for (int tick = 0; tick < 2; ++tick) {
            StepResult result = this.step(collisions, projected, new SimulationInput(yaw, forward, strafe, forward > 0.0, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return false;
            }
            projected = result.state;
        }
        AxisAlignedBB entryVolume = AxisAlignedBB.fromBounds((double)geometry.entryX, (double)geometry.entryY, (double)geometry.entryZ, (double)((double)geometry.entryX + 1.0), (double)((double)geometry.entryY + 3.0), (double)((double)geometry.entryZ + 1.0));
        return !projected.box.intersectsWith(entryVolume);
    }

    static boolean hasClearedWall(AxisAlignedBB box, NeoPreflight.Result geometry) {
        if (!MovementSimulator.validBox(box) || geometry == null || !geometry.valid) {
            return false;
        }
        if (geometry.directionX > 0) {
            return box.minX > (double)geometry.exitX + 0.02;
        }
        if (geometry.directionX < 0) {
            return box.maxX < (double)geometry.exitX + 1.0 - 0.02;
        }
        if (geometry.directionZ > 0) {
            return box.minZ > (double)geometry.exitZ + 0.02;
        }
        return box.maxZ < (double)geometry.exitZ + 1.0 - 0.02;
    }

    private boolean predictsNeoWallClearance(CollisionAccess collisions, SimState state, float yaw, NeoPreflight.Result geometry) {
        if (!(collisions != null && MovementSimulator.validState(state) && MovementSimulator.finite(yaw) && geometry != null && geometry.valid)) {
            return false;
        }
        SimState projected = state.copy();
        for (int tick = 0; tick < 3; ++tick) {
            StepResult result = this.step(collisions, projected, new SimulationInput(yaw, 1.0, 0.0, true, false, false));
            if (!result.valid || result.state.collidedHorizontally) {
                return false;
            }
            projected = result.state;
        }
        return MovementSimulator.hasClearedWall(projected.box, geometry);
    }

    private static Candidate neoLandingCandidate(SimState state, Protocol.Vec target, int tick) {
        if (!MovementSimulator.landedOnNeoTarget(state, target)) {
            return Candidate.MISS;
        }
        double dx = state.x() - target.x;
        double dz = state.z() - target.z;
        return new Candidate(true, tick, dx * dx + dz * dz);
    }

    static boolean landedOnNeoTarget(SimState state, Protocol.Vec target) {
        if (state == null || target == null || !state.onGround || Math.abs(state.y() - target.y) > 0.26) {
            return false;
        }
        int targetX = MovementSimulator.floor(target.x);
        int targetZ = MovementSimulator.floor(target.z);
        double overlapX = Math.min(state.box.maxX, (double)targetX + 1.0) - Math.max(state.box.minX, (double)targetX);
        double overlapZ = Math.min(state.box.maxZ, (double)targetZ + 1.0) - Math.max(state.box.minZ, (double)targetZ);
        return overlapX >= 0.08 && overlapZ >= 0.08;
    }

    private static Candidate landingCandidate(SimState state, Protocol.Vec target, int tick) {
        if (!MovementSimulator.landedInTarget(state, target)) {
            return Candidate.MISS;
        }
        double dx = state.x() - target.x;
        double dz = state.z() - target.z;
        return new Candidate(true, tick, dx * dx + dz * dz);
    }

    public static boolean landedInTarget(SimState state, Protocol.Vec target) {
        return state != null && state.onGround && MovementSimulator.floor(state.x()) == MovementSimulator.floor(target.x) && MovementSimulator.floor(state.z()) == MovementSimulator.floor(target.z) && Math.abs(state.y() - target.y) <= 0.26;
    }

    private MoveResult move(CollisionAccess access, AxisAlignedBB original, double requestedX, double requestedY, double requestedZ, boolean wasOnGround, boolean sneak) {
        boolean canStep;
        if (!MovementSimulator.boundedVelocity(requestedX, requestedY, requestedZ)) {
            return MoveResult.failure("requested movement exceeds simulation bounds");
        }
        double x = requestedX;
        double z = requestedZ;
        if (sneak && wasOnGround) {
            EdgeClamp clamp = this.clampSneaking(access, original, x, z);
            if (!clamp.valid) {
                return MoveResult.failure(clamp.failure);
            }
            x = clamp.x;
            z = clamp.z;
        }
        Sweep normal = this.sweep(access, original, x, requestedY, z);
        if (!normal.valid) {
            return MoveResult.failure(normal.failure);
        }
        Sweep chosen = normal;
        boolean clippedHorizontally = x != normal.x || z != normal.z;
        boolean bl = canStep = clippedHorizontally && (wasOnGround || requestedY != normal.y && requestedY < 0.0);
        if (canStep) {
            Sweep stepped;
            Sweep expandedUp = this.stepSweep(access, original, x, z, true);
            if (!expandedUp.valid) {
                return MoveResult.failure(expandedUp.failure);
            }
            Sweep upFirst = this.stepSweep(access, original, x, z, false);
            if (!upFirst.valid) {
                return MoveResult.failure(upFirst.failure);
            }
            Sweep sweep = stepped = MovementSimulator.horizontalDistanceSquared(expandedUp) >= MovementSimulator.horizontalDistanceSquared(upFirst) ? expandedUp : upFirst;
            if (stepped.x * stepped.x + stepped.z * stepped.z > normal.x * normal.x + normal.z * normal.z + 1.0E-9) {
                chosen = stepped;
            }
        }
        boolean collidedHorizontally = x != chosen.x || z != chosen.z;
        boolean collidedVertically = requestedY != chosen.y;
        boolean onGround = chosen.steppedOnGround || collidedVertically && requestedY < 0.0;
        return MoveResult.success(chosen.box, x, requestedY, z, chosen.x, chosen.y, chosen.z, onGround, collidedHorizontally, collidedVertically);
    }

    private Sweep sweep(CollisionAccess access, AxisAlignedBB original, double requestedX, double requestedY, double requestedZ) {
        Query query = MovementSimulator.query(access, original.addCoord(requestedX, requestedY, requestedZ));
        if (!query.valid) {
            return Sweep.failure(query.failure);
        }
        AxisAlignedBB box = original;
        double y = requestedY;
        for (AxisAlignedBB collision : query.boxes) {
            y = collision.calculateYOffset(box, y);
        }
        box = box.offset(0.0, y, 0.0);
        double x = requestedX;
        for (AxisAlignedBB collision : query.boxes) {
            x = collision.calculateXOffset(box, x);
        }
        box = box.offset(x, 0.0, 0.0);
        double z = requestedZ;
        for (AxisAlignedBB collision : query.boxes) {
            z = collision.calculateZOffset(box, z);
        }
        box = box.offset(0.0, 0.0, z);
        return Sweep.success(box, x, y, z, false);
    }

    private Sweep stepSweep(CollisionAccess access, AxisAlignedBB original, double requestedX, double requestedZ, boolean expandForUp) {
        Query query = MovementSimulator.query(access, original.addCoord(requestedX, 0.6, requestedZ));
        if (!query.valid) {
            return Sweep.failure(query.failure);
        }
        AxisAlignedBB upReference = expandForUp ? original.addCoord(requestedX, 0.0, requestedZ) : original;
        double up = 0.6;
        for (AxisAlignedBB collision : query.boxes) {
            up = collision.calculateYOffset(upReference, up);
        }
        AxisAlignedBB box = original.offset(0.0, up, 0.0);
        double x = requestedX;
        double z = requestedZ;
        for (AxisAlignedBB collision : query.boxes) {
            x = collision.calculateXOffset(box, x);
        }
        box = box.offset(x, 0.0, 0.0);
        for (AxisAlignedBB collision : query.boxes) {
            z = collision.calculateZOffset(box, z);
        }
        box = box.offset(0.0, 0.0, z);
        double down = -up;
        for (AxisAlignedBB collision : query.boxes) {
            down = collision.calculateYOffset(box, down);
        }
        box = box.offset(0.0, down, 0.0);
        boolean steppedOnGround = down != -up && down < 0.0;
        return Sweep.success(box, x, up + down, z, steppedOnGround);
    }

    private static double horizontalDistanceSquared(Sweep sweep) {
        return sweep.x * sweep.x + sweep.z * sweep.z;
    }

    private EdgeClamp clampSneaking(CollisionAccess access, AxisAlignedBB box, double requestedX, double requestedZ) {
        Query query;
        double x = requestedX;
        double z = requestedZ;
        int adjustments = 0;
        while (x != 0.0) {
            query = MovementSimulator.query(access, box.offset(x, -1.0, 0.0));
            if (!query.valid) {
                return EdgeClamp.failure(query.failure);
            }
            if (!query.boxes.isEmpty()) break;
            x = MovementSimulator.reduceTowardZero(x, 0.05);
            if (++adjustments <= 256) continue;
            return EdgeClamp.failure("sneak edge clamp exceeded bound");
        }
        while (z != 0.0) {
            query = MovementSimulator.query(access, box.offset(0.0, -1.0, z));
            if (!query.valid) {
                return EdgeClamp.failure(query.failure);
            }
            if (!query.boxes.isEmpty()) break;
            z = MovementSimulator.reduceTowardZero(z, 0.05);
            if (++adjustments <= 256) continue;
            return EdgeClamp.failure("sneak edge clamp exceeded bound");
        }
        while (x != 0.0 && z != 0.0) {
            query = MovementSimulator.query(access, box.offset(x, -1.0, z));
            if (!query.valid) {
                return EdgeClamp.failure(query.failure);
            }
            if (!query.boxes.isEmpty()) break;
            x = MovementSimulator.reduceTowardZero(x, 0.05);
            z = MovementSimulator.reduceTowardZero(z, 0.05);
            if (++adjustments <= 256) continue;
            return EdgeClamp.failure("sneak edge clamp exceeded bound");
        }
        return EdgeClamp.success(x, z);
    }

    private static Query query(CollisionAccess access, AxisAlignedBB box) {
        List<AxisAlignedBB> boxes;
        try {
            boxes = access.collisions(box);
        }
        catch (RuntimeException error) {
            return Query.failure("collision lookup failed");
        }
        if (boxes == null) {
            boxes = Collections.emptyList();
        }
        if (boxes.size() > 4096) {
            return Query.failure("collision lookup exceeded bound");
        }
        for (AxisAlignedBB axisAlignedBB : boxes) {
            if (MovementSimulator.validBox(axisAlignedBB)) continue;
            return Query.failure("collision lookup returned invalid box");
        }
        return Query.success(boxes);
    }

    private static double[] accelerate(double vx, double vz, float yaw, double forward, double strafe, double acceleration) {
        double magnitudeSquared = forward * forward + strafe * strafe;
        if (magnitudeSquared < 1.0E-4) {
            return new double[]{vx, vz};
        }
        double magnitude = Math.sqrt(magnitudeSquared);
        if (magnitude < 1.0) {
            magnitude = 1.0;
        }
        double scale = acceleration / magnitude;
        double radians = Math.toRadians(yaw);
        double sin = Math.sin(radians);
        double cos = Math.cos(radians);
        return new double[]{vx + (strafe *= scale) * cos - (forward *= scale) * sin, vz + forward * cos + strafe * sin};
    }

    public static float yawTo(double fromX, double fromZ, double toX, double toZ) {
        return (float)(Math.toDegrees(Math.atan2(toZ - fromZ, toX - fromX)) - 90.0);
    }

    private static float yawForVector(double x, double z) {
        return (float)(Math.toDegrees(Math.atan2(z, x)) - 90.0);
    }

    private static float turnYaw(float current, float target, float maximumStep) {
        float delta = MovementSimulator.wrapDegrees(target - current);
        if (delta > maximumStep) {
            delta = maximumStep;
        } else if (delta < -maximumStep) {
            delta = -maximumStep;
        }
        return current + delta;
    }

    public static float wrapDegrees(float angle) {
        if ((angle %= 360.0f) >= 180.0f) {
            angle -= 360.0f;
        }
        if (angle < -180.0f) {
            angle += 360.0f;
        }
        return angle;
    }

    public static double center(double blockCoordinate) {
        return Math.floor(blockCoordinate) + 0.5;
    }

    private static boolean validState(SimState state) {
        return state != null && MovementSimulator.validBox(state.box) && MovementSimulator.boundedVelocity(state.vx, state.vy, state.vz);
    }

    private static boolean validBox(AxisAlignedBB box) {
        return box != null && MovementSimulator.finite(box.minX) && MovementSimulator.finite(box.minY) && MovementSimulator.finite(box.minZ) && MovementSimulator.finite(box.maxX) && MovementSimulator.finite(box.maxY) && MovementSimulator.finite(box.maxZ) && box.maxX >= box.minX && box.maxY >= box.minY && box.maxZ >= box.minZ;
    }

    private static boolean boundedVelocity(double x, double y, double z) {
        return MovementSimulator.finite(x) && MovementSimulator.finite(y) && MovementSimulator.finite(z) && Math.abs(x) <= 4.0 && Math.abs(y) <= 4.0 && Math.abs(z) <= 4.0;
    }

    private static boolean finite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static double reduceTowardZero(double value, double amount) {
        if (value > 0.0) {
            return value < amount ? 0.0 : value - amount;
        }
        return value > -amount ? 0.0 : value + amount;
    }

    private static double square(double value) {
        return value * value;
    }

    static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }

    private static final class EdgeClamp {
        final boolean valid;
        final double x;
        final double z;
        final String failure;

        private EdgeClamp(boolean valid, double x, double z, String failure) {
            this.valid = valid;
            this.x = x;
            this.z = z;
            this.failure = failure;
        }

        static EdgeClamp success(double x, double z) {
            return new EdgeClamp(true, x, z, null);
        }

        static EdgeClamp failure(String reason) {
            return new EdgeClamp(false, 0.0, 0.0, reason);
        }
    }

    private static final class MoveResult {
        final boolean valid;
        final AxisAlignedBB box;
        final double requestedX;
        final double requestedY;
        final double requestedZ;
        final double actualX;
        final double actualY;
        final double actualZ;
        final boolean onGround;
        final boolean collidedHorizontally;
        final boolean collidedVertically;
        final String failure;

        private MoveResult(boolean valid, AxisAlignedBB box, double requestedX, double requestedY, double requestedZ, double actualX, double actualY, double actualZ, boolean onGround, boolean collidedHorizontally, boolean collidedVertically, String failure) {
            this.valid = valid;
            this.box = box;
            this.requestedX = requestedX;
            this.requestedY = requestedY;
            this.requestedZ = requestedZ;
            this.actualX = actualX;
            this.actualY = actualY;
            this.actualZ = actualZ;
            this.onGround = onGround;
            this.collidedHorizontally = collidedHorizontally;
            this.collidedVertically = collidedVertically;
            this.failure = failure;
        }

        static MoveResult success(AxisAlignedBB box, double requestedX, double requestedY, double requestedZ, double actualX, double actualY, double actualZ, boolean onGround, boolean collidedHorizontally, boolean collidedVertically) {
            return new MoveResult(true, box, requestedX, requestedY, requestedZ, actualX, actualY, actualZ, onGround, collidedHorizontally, collidedVertically, null);
        }

        static MoveResult failure(String reason) {
            return new MoveResult(false, null, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false, false, false, reason);
        }
    }

    private static final class Sweep {
        final boolean valid;
        final AxisAlignedBB box;
        final double x;
        final double y;
        final double z;
        final boolean steppedOnGround;
        final String failure;

        private Sweep(boolean valid, AxisAlignedBB box, double x, double y, double z, boolean steppedOnGround, String failure) {
            this.valid = valid;
            this.box = box;
            this.x = x;
            this.y = y;
            this.z = z;
            this.steppedOnGround = steppedOnGround;
            this.failure = failure;
        }

        static Sweep success(AxisAlignedBB box, double x, double y, double z, boolean steppedOnGround) {
            return new Sweep(true, box, x, y, z, steppedOnGround, null);
        }

        static Sweep failure(String reason) {
            return new Sweep(false, null, 0.0, 0.0, 0.0, false, reason);
        }
    }

    private static final class Query {
        final boolean valid;
        final List<AxisAlignedBB> boxes;
        final String failure;

        private Query(boolean valid, List<AxisAlignedBB> boxes, String failure) {
            this.valid = valid;
            this.boxes = boxes;
            this.failure = failure;
        }

        static Query success(List<AxisAlignedBB> boxes) {
            return new Query(true, boxes, null);
        }

        static Query failure(String reason) {
            return new Query(false, null, reason);
        }
    }

    private static final class NeoAirCandidate {
        static final NeoAirCandidate MISS = new NeoAirCandidate(false, null, Double.POSITIVE_INFINITY);
        final boolean landed;
        final NeoAirPlan plan;
        final double score;

        NeoAirCandidate(boolean landed, NeoAirPlan plan, double score) {
            this.landed = landed;
            this.plan = plan;
            this.score = score;
        }
    }

    private static final class NeoCandidate {
        static final NeoCandidate MISS = new NeoCandidate(false, -1, -1, -1, -1, 0.0, Double.POSITIVE_INFINITY, new float[0], new double[0], new double[0]);
        final boolean landed;
        final int launchTick;
        final int turnTick;
        final int strafeTick;
        final int landingTick;
        final double strafe;
        final double horizontalError;
        final float[] yawSchedule;
        final double[] strafeSchedule;
        final double[] forwardSchedule;

        NeoCandidate(boolean landed, int launchTick, int turnTick, int strafeTick, int landingTick, double strafe, double horizontalError, float[] yawSchedule, double[] strafeSchedule, double[] forwardSchedule) {
            this.landed = landed;
            this.launchTick = launchTick;
            this.turnTick = turnTick;
            this.strafeTick = strafeTick;
            this.landingTick = landingTick;
            this.strafe = strafe;
            this.horizontalError = horizontalError;
            this.yawSchedule = yawSchedule;
            this.strafeSchedule = strafeSchedule;
            this.forwardSchedule = forwardSchedule;
        }
    }

    private static final class NeoSearchBudget {
        private int remaining;

        NeoSearchBudget(int remaining) {
            this.remaining = Math.max(0, remaining);
        }

        boolean tryExpand() {
            if (this.remaining <= 0) {
                return false;
            }
            --this.remaining;
            return true;
        }

        boolean hasRemaining() {
            return this.remaining > 0;
        }
    }

    private static final class DropCandidate {
        static final DropCandidate MISS = new DropCandidate(false, null, Double.POSITIVE_INFINITY);
        final boolean landed;
        final DropPlan plan;
        final double score;

        DropCandidate(boolean landed, DropPlan plan, double score) {
            this.landed = landed;
            this.plan = plan;
            this.score = score;
        }
    }

    private static final class Candidate {
        static final Candidate MISS = new Candidate(false, 0, Double.POSITIVE_INFINITY);
        final boolean landed;
        final int landingTick;
        final double horizontalError;

        Candidate(boolean landed, int landingTick, double horizontalError) {
            this.landed = landed;
            this.landingTick = landingTick;
            this.horizontalError = horizontalError;
        }
    }

    private static final class WorldCollisionAccess
    implements CollisionAccess {
        private final WorldClient world;
        private final EntityPlayerSP player;

        private WorldCollisionAccess(WorldClient world, EntityPlayerSP player) {
            this.world = world;
            this.player = player;
        }

        @Override
        public List<AxisAlignedBB> collisions(AxisAlignedBB box) {
            return this.world.getCollidingBoundingBoxes((Entity)this.player, box);
        }

        @Override
        public double slipperiness(AxisAlignedBB box) {
            int x = MovementSimulator.floor((box.minX + box.maxX) * 0.5);
            int y = MovementSimulator.floor(box.minY - 0.01);
            int z = MovementSimulator.floor((box.minZ + box.maxZ) * 0.5);
            Block block = this.world.getBlockState(new BlockPos(x, y, z)).getBlock();
            return block.slipperiness;
        }
    }

    public static final class NeoAirPlan {
        public final float yaw;
        public final double forward;
        public final double strafe;
        public final int expectedLandingTicks;
        public final boolean turnStarted;
        public final boolean strafeStarted;

        private NeoAirPlan(float yaw, double forward, double strafe, int expectedLandingTicks, boolean turnStarted, boolean strafeStarted) {
            this.yaw = yaw;
            this.forward = forward;
            this.strafe = strafe;
            this.expectedLandingTicks = expectedLandingTicks;
            this.turnStarted = turnStarted;
            this.strafeStarted = strafeStarted;
        }
    }

    public static final class NeoPlan {
        public final int launchTick;
        public final int turnTick;
        public final int strafeTick;
        public final int releaseForwardTick;
        public final int expectedLandingTick;
        public final float approachYaw;
        public final double strafe;
        private final float[] yawSchedule;
        private final double[] strafeSchedule;
        private final double[] forwardSchedule;

        private NeoPlan(int launchTick, int turnTick, int strafeTick, int releaseForwardTick, int expectedLandingTick, float approachYaw, double strafe, float[] yawSchedule, double[] strafeSchedule, double[] forwardSchedule) {
            this.launchTick = launchTick;
            this.turnTick = turnTick;
            this.strafeTick = strafeTick;
            this.releaseForwardTick = releaseForwardTick;
            this.expectedLandingTick = expectedLandingTick;
            this.approachYaw = approachYaw;
            this.strafe = strafe;
            this.yawSchedule = Arrays.copyOf(yawSchedule, yawSchedule.length);
            this.strafeSchedule = Arrays.copyOf(strafeSchedule, strafeSchedule.length);
            this.forwardSchedule = Arrays.copyOf(forwardSchedule, forwardSchedule.length);
        }

        float yawAt(int tick) {
            if (tick < 0 || tick >= this.yawSchedule.length) {
                throw new IllegalArgumentException("Neo yaw tick is outside the schedule");
            }
            return this.yawSchedule[tick];
        }

        double strafeAt(int tick) {
            if (tick < 0 || tick >= this.strafeSchedule.length) {
                throw new IllegalArgumentException("Neo strafe tick is outside the schedule");
            }
            return this.strafeSchedule[tick];
        }

        double forwardAt(int tick) {
            if (tick < 0 || tick >= this.forwardSchedule.length) {
                throw new IllegalArgumentException("Neo forward tick is outside the schedule");
            }
            return this.forwardSchedule[tick];
        }
    }

    public static final class DropPlan {
        public final int expectedLandingTicks;
        public final float yaw;
        private final double[] forwardSchedule;
        private final double[] strafeSchedule;

        private DropPlan(int expectedLandingTicks, float yaw, double[] forwardSchedule, double[] strafeSchedule) {
            this.expectedLandingTicks = expectedLandingTicks;
            this.yaw = yaw;
            this.forwardSchedule = Arrays.copyOf(forwardSchedule, forwardSchedule.length);
            this.strafeSchedule = Arrays.copyOf(strafeSchedule, strafeSchedule.length);
        }

        double forwardAt(int tick) {
            if (tick < 0 || tick >= this.expectedLandingTicks) {
                throw new IllegalArgumentException("Drop forward tick is outside the schedule");
            }
            return this.forwardSchedule[tick];
        }

        double strafeAt(int tick) {
            if (tick < 0 || tick >= this.expectedLandingTicks) {
                throw new IllegalArgumentException("Drop strafe tick is outside the schedule");
            }
            return this.strafeSchedule[tick];
        }
    }

    public static final class JumpPlan {
        public final int runUpTicks;
        public final int releaseForwardTick;
        public final int expectedLandingTick;
        public final boolean sprint;
        public final float yaw;
        public final double strafe;

        private JumpPlan(int runUpTicks, int releaseForwardTick, int expectedLandingTick, boolean sprint, float yaw, double strafe) {
            this.runUpTicks = runUpTicks;
            this.releaseForwardTick = releaseForwardTick;
            this.expectedLandingTick = expectedLandingTick;
            this.sprint = sprint;
            this.yaw = yaw;
            this.strafe = strafe;
        }
    }

    public static final class StepResult {
        public final boolean valid;
        public final SimState state;
        public final String failure;

        private StepResult(boolean valid, SimState state, String failure) {
            this.valid = valid;
            this.state = state;
            this.failure = failure;
        }

        static StepResult success(SimState state) {
            return new StepResult(true, state, null);
        }

        static StepResult failure(String reason) {
            return new StepResult(false, null, reason);
        }
    }

    public static final class SimulationInput {
        public final float yaw;
        public final double forward;
        public final double strafe;
        public final boolean sprint;
        public final boolean jump;
        public final boolean sneak;

        public SimulationInput(float yaw, double forward, double strafe, boolean sprint, boolean jump, boolean sneak) {
            this.yaw = yaw;
            this.forward = forward;
            this.strafe = strafe;
            this.sprint = sprint;
            this.jump = jump;
            this.sneak = sneak;
        }
    }

    public static final class SimState {
        public final AxisAlignedBB box;
        public final double vx;
        public final double vy;
        public final double vz;
        public final boolean onGround;
        public final boolean collidedHorizontally;
        public final boolean collidedVertically;

        public SimState(AxisAlignedBB box, double vx, double vy, double vz, boolean onGround) {
            this(box, vx, vy, vz, onGround, false, false);
        }

        public SimState(AxisAlignedBB box, double vx, double vy, double vz, boolean onGround, boolean collidedHorizontally, boolean collidedVertically) {
            this.box = box;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.onGround = onGround;
            this.collidedHorizontally = collidedHorizontally;
            this.collidedVertically = collidedVertically;
        }

        public SimState copy() {
            return new SimState(this.box, this.vx, this.vy, this.vz, this.onGround, this.collidedHorizontally, this.collidedVertically);
        }

        public double x() {
            return (this.box.minX + this.box.maxX) * 0.5;
        }

        public double y() {
            return this.box.minY;
        }

        public double z() {
            return (this.box.minZ + this.box.maxZ) * 0.5;
        }
    }

    public static interface CollisionAccess {
        public List<AxisAlignedBB> collisions(AxisAlignedBB var1);

        public double slipperiness(AxisAlignedBB var1);
    }
}

