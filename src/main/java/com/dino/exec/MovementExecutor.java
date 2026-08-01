package com.dino.exec;

import com.dino.interaction.BlockInteractionController;
import com.dino.protocol.Protocol;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;

/**
 * Abstract base for per-movement-type executors.
 *
 * <h3>Critical invariant: atomic InputFrame per tick</h3>
 * Every call to {@link #onTick} MUST set {@link #lastFrame} to a complete,
 * non-null {@link InputFrame} before returning — even on error.  The
 * orchestrator applies {@code lastFrame} atomically via
 * {@link ClientInput#apply(InputFrame)} after every tick.
 */
public abstract class MovementExecutor {

    // ── Shared infrastructure (set by PathExecutor before use) ──────

    protected Minecraft minecraft;
    protected ClientInput input;
    protected MovementSimulator simulator;
    protected BlockInteractionController interactions;

    protected WorldClient world() {
        return minecraft != null && minecraft.theWorld instanceof WorldClient
            ? (WorldClient) minecraft.theWorld : null;
    }

    /**
     * Returns true if the block two above the player's feet is replaceable
     * (air/replaceable), so a sprint-jump won't collide with a ceiling.
     */
    protected boolean hasHeadroom(EntityPlayerSP player) {
        WorldClient w = world();
        if (w == null || player == null) return false;
        int bx = floor(player.posX);
        int by = floor(player.getEntityBoundingBox().minY) + 2;
        int bz = floor(player.posZ);
        BlockPos pos = new BlockPos(bx, by, bz);
        if (!w.isBlockLoaded(pos)) return false;
        return w.getBlockState(pos).getBlock().getMaterial().isReplaceable();
    }

    // ── Per-tick output ────────────────────────────────────────────

    protected InputFrame lastFrame = InputFrame.IDLE;

    // ── Per-move tick counters ─────────────────────────────────────

    protected int moveTicks;
    protected int movementTicks;
    protected int planTicks;

    // ── Path-derived options (set by PathExecutor per move) ────────

    protected boolean allowSprintJump;

    void setOptions(Protocol.Options options) {
        this.allowSprintJump = options != null && options.allowSprintJump;
    }

    // ── No-progress / stuck detection ──────────────────────────────

    protected int noProgressTicks;
    protected double bestDistanceSquared;
    protected int stuckTickLimit = 80;

    // ── Turn constants ─────────────────────────────────────────────
    // Walk/steering yaw rate. Cranked to 45°/tick for snappier navigation.
    // NOTE: precise-launch executors (Jump 16f, Bridge/Drop/Neo 12f) keep their
    // own slower hardcoded rates so they can zero in on the exact launch yaw;
    // the jump/neo sims assume an already-aligned heading and would misfire if
    // the alignment turn over-shot in 45° steps.
    protected static final float MAX_YAW_RATE = 45.0f;
    protected static final float MAX_PITCH_RATE = 10.0f;

    // ── Constructor ────────────────────────────────────────────────

    protected MovementExecutor() {}

    public void configure(Minecraft minecraft, ClientInput input,
                          MovementSimulator simulator,
                          BlockInteractionController interactions) {
        this.minecraft = minecraft;
        this.input = input;
        this.simulator = simulator;
        this.interactions = interactions;
    }

    // ── Pipeline ───────────────────────────────────────────────────

    public void onInit(Protocol.Move move, int index, Protocol.Path path) {
        reset();
    }

    public abstract TickResult onTick(Protocol.Move move, int tick,
                                      int index, Protocol.Path path);

    public InputFrame getLastFrame() { return lastFrame; }

    // ── Per-move state ─────────────────────────────────────────────

    protected void reset() {
        moveTicks = 0;
        movementTicks = 0;
        planTicks = 0;
        noProgressTicks = 0;
        bestDistanceSquared = Double.POSITIVE_INFINITY;
        lastFrame = InputFrame.IDLE;
        stuckTickLimit = 80;
    }

    // ── Stuck detection ────────────────────────────────────────────

    protected TickResult monitorProgress(Protocol.Vec exit) {
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) return TickResult.CONTINUE;
        double dx = player.posX - exit.x;
        double dy = (player.getEntityBoundingBox().minY) - exit.y;
        double dz = player.posZ - exit.z;
        double distSq = dx * dx + dy * dy + dz * dz;

        if (distSq < bestDistanceSquared - 1e-7) {
            bestDistanceSquared = distSq;
            noProgressTicks = 0;
        } else {
            noProgressTicks++;
        }
        if (noProgressTicks >= stuckTickLimit) {
            lastFrame = InputFrame.IDLE;
            return TickResult.ERROR_CANCEL;
        }
        return TickResult.CONTINUE;
    }

    // ── Movement frame builders ────────────────────────────────────

    protected static InputFrame movementFrame(Float yaw, Float pitch,
                                               boolean forward, double strafe,
                                               boolean jump, boolean sprint,
                                               boolean sneak) {
        boolean left = strafe < -0.01;
        boolean right = strafe > 0.01;
        return new InputFrame(forward, false, left, right, jump, sneak, sprint,
            false, false, yaw, pitch);
    }

    protected static InputFrame signedMovementFrame(float yaw, boolean forward,
                                                     boolean left, boolean right,
                                                     boolean jump) {
        return new InputFrame(forward, false, left, right, jump, false, false,
            false, false, yaw, null);
    }

    protected static InputFrame holdSneak() {
        return new InputFrame(false, false, false, false, false, true, false,
            false, false, null, null);
    }

    protected static InputFrame holdSneak(float yaw) {
        return new InputFrame(false, false, false, false, false, true, false,
            false, false, yaw, null);
    }

    // ── Smooth turning ─────────────────────────────────────────────

    protected static float smoothTurnToward(float cur, float target, float maxRate) {
        float delta = MathHelper.wrapAngleTo180_float(target - cur);
        if (Math.abs(delta) <= maxRate) return target;
        return cur + Math.signum(delta) * maxRate;
    }

    protected static float smoothTurnTowardPitch(float cur, float target, float maxRate) {
        float delta = MathHelper.clamp_float(target, -90f, 90f) - cur;
        if (Math.abs(delta) <= maxRate) return target;
        return cur + Math.signum(delta) * maxRate;
    }

    protected static float yawTo(EntityPlayerSP player, Protocol.Vec target) {
        return MovementSimulator.yawTo(player.posX, player.posZ, target.x, target.z);
    }

    // ── Geometry helpers ───────────────────────────────────────────

    protected static double horizontalDistanceSquared(EntityPlayerSP player,
                                                       Protocol.Vec target) {
        double dx = player.posX - target.x;
        double dz = player.posZ - target.z;
        return dx * dx + dz * dz;
    }

    protected static double distanceSquared(EntityPlayerSP player,
                                             Protocol.Vec target) {
        double dx = player.posX - target.x;
        double dy = player.getEntityBoundingBox().minY - target.y;
        double dz = player.posZ - target.z;
        return dx * dx + dy * dy + dz * dz;
    }

    protected static boolean withinExit(EntityPlayerSP player, Protocol.Vec exit,
                                         double xzTolerance, double yTolerance) {
        double dx = Math.abs(player.posX - exit.x);
        double dy = Math.abs(player.getEntityBoundingBox().minY - exit.y);
        double dz = Math.abs(player.posZ - exit.z);
        return dx <= xzTolerance && dy <= yTolerance && dz <= xzTolerance;
    }

    protected static boolean groundedInTargetBlock(EntityPlayerSP player,
                                                    Protocol.Vec exit) {
        if (!player.onGround) return false;
        int bx = MathHelper.floor_double(exit.x);
        int bz = MathHelper.floor_double(exit.z);
        return MathHelper.floor_double(player.posX) == bx
            && MathHelper.floor_double(player.posZ) == bz
            && Math.abs(player.getEntityBoundingBox().minY - exit.y) < 0.5;
    }

    protected static boolean reached(EntityPlayerSP player, Protocol.Vec exit,
                                      boolean requireGround, double hTol) {
        if (requireGround && !player.onGround) return false;
        return withinExit(player, exit, hTol, 0.26);
    }

    // ── Per-move-kind constants ────────────────────────────────────

    protected static int hardLimit(Protocol.Move move) {
        switch (move.kind) {
            case ASCEND: return 65;
            case GAP_JUMP: case PARKOUR_DIAGONAL: return 95;
            case NEO: return 145;
            case SWIM: return 110;
            case CLIMB:
                return 35 + Math.min(160,
                    (int)Math.ceil(Math.abs(move.exit.y - move.entry.y) * 20.0));
            case DROP: case STRAIGHT_DOWN:
                return 45 + Math.min(120,
                    (int)Math.ceil(Math.abs(move.exit.y - move.entry.y) * 10.0));
            case BRIDGE: return 75;
            case TOWER: return 110;
            default: return 55;
        }
    }

    protected static int interactionBudget(Protocol.Move move) {
        return Math.min(16, move.actions.size()) * 285;
    }

    protected static double arrivalTolerance(Protocol.Move move) {
        if (move == null) return 0.3;
        switch (move.kind) {
            case GAP_JUMP: case PARKOUR_DIAGONAL: return 0.55;
            case ASCEND: return 0.45;
            case DROP: case STRAIGHT_DOWN: return 0.35;
            case SWIM: case CLIMB: return 0.42;
            case BRIDGE: return 0.3;
            default: return 0.3;
        }
    }

    protected static boolean allowsAutomaticArrival(Protocol.Move move) {
        if (move == null) return false;
        switch (move.kind) {
            case ASCEND: case GAP_JUMP: case PARKOUR_DIAGONAL:
            case NEO: case BRIDGE: case TOWER:
                return false;
            default:
                return true;
        }
    }

    protected static int floor(double v) {
        int i = (int) v;
        return v < (double) i ? i - 1 : i;
    }

    protected static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
