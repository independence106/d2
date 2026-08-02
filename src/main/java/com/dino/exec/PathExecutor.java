package com.dino.exec;

import com.dino.interaction.BlockInteractionController;
import com.dino.protocol.Protocol;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.block.state.IBlockState;

/**
 * Tick-driven orchestrator that delegates to {@link MovementExecutor} subclasses.
 */
public final class PathExecutor {

    private final Minecraft minecraft;
    private final ClientInput input;
    private final MovementSimulator simulator;
    private final Listener listener;
    private final BlockInteractionController interactions;

    private final WalkExecutor walkExecutor;
    private final JumpExecutor jumpExecutor;
    private final DropExecutor dropExecutor;
    private final NeoExecutor neoExecutor;
    private final SwimExecutor swimExecutor;
    private final ClimbExecutor climbExecutor;
    private final StraightDownExecutor straightDownExecutor;
    private final BridgeExecutor bridgeExecutor;
    private final TowerExecutor towerExecutor;
    private MovementExecutor currentExecutor;

    private Protocol.Path path;
    private Protocol.Options currentOptions = Protocol.Options.DEFAULT;
    private boolean paused;
    private int moveIndex;
    private int moveTicks;
    private int movementTicks;
    private MoveActionStateMachine actionState;
    private int noProgressTicks;
    private double bestDistanceSquared = Double.POSITIVE_INFINITY;

    public PathExecutor(Minecraft minecraft, ClientInput input, Listener listener) {
        this.minecraft = minecraft;
        this.input = input;
        this.listener = listener;
        this.simulator = new MovementSimulator();
        this.interactions = new BlockInteractionController(minecraft);

        walkExecutor = new WalkExecutor();
        jumpExecutor = new JumpExecutor();
        dropExecutor = new DropExecutor();
        neoExecutor = new NeoExecutor();
        swimExecutor = new SwimExecutor();
        climbExecutor = new ClimbExecutor();
        straightDownExecutor = new StraightDownExecutor();
        bridgeExecutor = new BridgeExecutor();
        towerExecutor = new TowerExecutor();

        MovementExecutor[] all = {walkExecutor, jumpExecutor, dropExecutor,
            neoExecutor, swimExecutor, climbExecutor, straightDownExecutor,
            bridgeExecutor, towerExecutor};
        for (MovementExecutor ex : all) {
            ex.configure(minecraft, input, simulator, interactions);
        }
    }

    // ── Public API ─────────────────────────────────────────────────

    public boolean start(Protocol.Path nextPath) {
        return start(nextPath, Protocol.Options.DEFAULT);
    }

    public boolean start(Protocol.Path nextPath, Protocol.Options options) {
        cancel(false);
        EntityPlayerSP player = minecraft.thePlayer;
        WorldClient world = minecraft.theWorld;
        if (player == null || world == null || nextPath == null || nextPath.moves.isEmpty()) {
            input.releaseAll();
            return false;
        }
        Protocol.Move first = nextPath.moves.get(0);
        if (!nearEntry(player, first.entry, 0.9, 1.0)) {
            input.releaseAll();
            return false;
        }
        path = nextPath;
        currentOptions = options != null ? options : Protocol.Options.DEFAULT;
        moveIndex = 0;
        resetMoveState();
        listener.onMoveChanged(0);
        return true;
    }

    public void tick() {
        if (path == null) return;
        paused = false;

        EntityPlayerSP player = minecraft.thePlayer;
        WorldClient world = minecraft.theWorld;
        if (player == null || world == null) { fail("world or player disappeared"); return; }
        String unsupported = unsupportedControlState(
            player.ridingEntity != null, player.capabilities.isFlying, player.noClip);
        if (unsupported != null) { fail(unsupported); return; }

        // Auto-advance reached non-atomic moves
        while (path != null) {
            Protocol.Move pending = currentMove();
            String supportIssue = unsupportedSupportPhysics(world, pending);
            if (supportIssue != null) { fail(supportIssue); return; }
            if (!ensureActionState(pending)) return;
            if (!actionState.allActionsComplete()
                || !allowsAutomaticArrival(pending)
                || !moveReachedForPath(player, pending)) break;
            if (completeMove()) continue;
            return;
        }

        Protocol.Path executingPath = path;
        int executingIndex = moveIndex;
        Protocol.Move move = currentMove();
        moveTicks++;

        int hardLimit = hardLimit(move) + interactionBudget(move);
        if (moveTicks > hardLimit) {
            fail(move.kind + " exceeded " + hardLimit + " ticks"); return;
        }

        if (actionState.stage() == MoveActionStateMachine.Stage.BEFORE) {
            InputFrame actionFrame = tickInteraction(player);
            if (path == executingPath && moveIndex == executingIndex) input.apply(actionFrame);
            return;
        }
        if (actionState.stage() == MoveActionStateMachine.Stage.MOVEMENT
            && actionState.hasPendingDuring()
            && shouldBeginDuring(move, player, actionState.pendingDuringAction())) {
            actionState.beginDuring();
        }
        if (actionState.stage() == MoveActionStateMachine.Stage.DURING) {
            InputFrame actionFrame = tickInteraction(player);
            if (path == executingPath && moveIndex == executingIndex) input.apply(actionFrame);
            return;
        }

        movementTicks++;
        currentExecutor = executorFor(move);
        TickResult result = currentExecutor.onTick(move, moveTicks, moveIndex, path);
        InputFrame frame = currentExecutor.getLastFrame();

        if (path == null || path != executingPath || moveIndex != executingIndex) return;

        if (result == TickResult.COMPLETE) {
            completeMove();
        } else if (result == TickResult.ERROR_CANCEL) {
            fail(currentExecutor.getClass().getSimpleName() + " cancelled: " + move.kind); return;
        } else if (result == TickResult.ERROR_ABORT) {
            fail("executor aborted: " + move.kind); return;
        }

        if (move.kind != Protocol.MovementKind.NEO) monitorProgress(player, move);
        if (path != null) input.apply(frame);
    }

    public void cancel() { cancel(false); }

    public void pause() {
        if (path != null) {
            if (interactions.isActive()) { fail("block interaction was canceled by client GUI pause"); return; }
            input.releaseAll();
            paused = true;
        }
    }

    public boolean isActive() { return path != null; }
    public MovementSimulator getSimulator() { return simulator; }
    public boolean isAtomicMovementActive() {
        return path != null && currentMove().kind == Protocol.MovementKind.NEO;
    }
    public Protocol.Path path() { return path; }
    public int moveIndex() { return moveIndex; }

    // ── Executor dispatch ──────────────────────────────────────────

    private MovementExecutor executorFor(Protocol.Move move) {
        switch (move.kind) {
            case WALK: case DIAGONAL_WALK: return walkExecutor;
            case ASCEND: case GAP_JUMP: case PARKOUR_DIAGONAL: return jumpExecutor;
            case DROP: return dropExecutor;
            case NEO: return neoExecutor;
            case SWIM: return swimExecutor;
            case CLIMB: return climbExecutor;
            case STRAIGHT_DOWN: return straightDownExecutor;
            case BRIDGE: return bridgeExecutor;
            case TOWER: return towerExecutor;
            default: throw new IllegalArgumentException("unsupported: " + move.kind);
        }
    }

    // ── Move lifecycle ─────────────────────────────────────────────

    private Protocol.Move currentMove() { return path.moves.get(moveIndex); }

    private boolean completeMove() {
        actionState.movementCompleted();
        interactions.cancel();
        moveIndex++;
        if (moveIndex >= path.moves.size()) {
            input.releaseAll(); path = null; listener.onPathCompleted(); return false;
        }
        resetMoveState();
        listener.onMoveChanged(moveIndex);
        return true;
    }

    private void resetMoveState() {
        moveTicks = 0; movementTicks = 0;
        noProgressTicks = 0; bestDistanceSquared = Double.POSITIVE_INFINITY;
        actionState = null; currentExecutor = null;
        Protocol.Move m = currentMove();
        walkExecutor.onInit(m, moveIndex, path);
        jumpExecutor.onInit(m, moveIndex, path);
        dropExecutor.onInit(m, moveIndex, path);
        neoExecutor.onInit(m, moveIndex, path);
        swimExecutor.onInit(m, moveIndex, path);
        climbExecutor.onInit(m, moveIndex, path);
        straightDownExecutor.onInit(m, moveIndex, path);
        bridgeExecutor.onInit(m, moveIndex, path);
        towerExecutor.onInit(m, moveIndex, path);
        walkExecutor.setOptions(currentOptions);
    }

    private void cancel(boolean notifyFailure) {
        input.releaseAll(); interactions.cancel();
        if (notifyFailure && path != null) listener.onPathFailed("canceled");
        path = null; actionState = null; currentExecutor = null;
    }

    private void fail(String reason) {
        input.releaseAll(); interactions.cancel();
        Protocol.Move failed = path != null ? currentMove() : null;
        path = null; actionState = null; currentExecutor = null;
        listener.onPathFailed(reason, failed);
    }

    // ── Block interaction ──────────────────────────────────────────

    private InputFrame tickInteraction(EntityPlayerSP player) {
        Protocol.BlockAction action = actionState.currentAction();
        if (action == null) { fail("block-action state had no current action"); return InputFrame.IDLE; }
        BlockInteractionController.Result result = interactions.result();
        if (result == BlockInteractionController.Result.IDLE) {
            result = interactions.begin(action);
            if (result == BlockInteractionController.Result.FAILED) return failInteraction(action);
            if (result == BlockInteractionController.Result.SUCCESS) { actionState.actionSucceeded(); interactions.cancel(); return InputFrame.IDLE; }
            actionState.controllerBegun();
            InputFrame frame = interactionFrame(player);
            if (path != null) actionState.noteInteractionFrameHeld();
            return frame;
        }
        if (result == BlockInteractionController.Result.FAILED) return failInteraction(action);
        if (result == BlockInteractionController.Result.SUCCESS) { actionState.actionSucceeded(); interactions.cancel(); return InputFrame.IDLE; }
        if (!actionState.controllerMayTick()) { InputFrame frame = interactionFrame(player); if (path != null) actionState.noteInteractionFrameHeld(); return frame; }
        result = interactions.tick();
        if (result == BlockInteractionController.Result.FAILED) return failInteraction(action);
        if (result == BlockInteractionController.Result.SUCCESS) { actionState.actionSucceeded(); interactions.cancel(); return InputFrame.IDLE; }
        InputFrame frame = interactionFrame(player);
        if (path != null) actionState.noteInteractionFrameHeld();
        return frame;
    }

    private InputFrame interactionFrame(EntityPlayerSP player) {
        BlockInteractionController.Look look = interactions.look();
        if (look == null) { fail("block interaction did not provide a finite look target"); return InputFrame.IDLE; }
        float yaw = smoothTurnToward(player.rotationYaw, look.yaw, 14f);
        float pitch = smoothTurnTowardPitch(player.rotationPitch, look.pitch, 10f);
        return new InputFrame(false, false, false, false, false, interactions.requiresSneak(), false, false, false, yaw, pitch);
    }

    private InputFrame failInteraction(Protocol.BlockAction action) {
        String detail = interactions.failureReason();
        if (detail == null || detail.isEmpty()) detail = "unspecified controller failure";
        fail("block action " + action.kind + " at " + action.pos + " failed: " + detail);
        return InputFrame.IDLE;
    }

    private boolean shouldBeginDuring(Protocol.Move move, EntityPlayerSP player, Protocol.BlockAction action) {
        return duringActionReady(move.kind, player, action);
    }

    private boolean ensureActionState(Protocol.Move move) {
        if (actionState != null) return true;
        actionState = new MoveActionStateMachine(move.actions);
        if (actionState == null) { fail("invalid block-action plan"); return false; }
        return true;
    }

    // ── Progress monitoring ────────────────────────────────────────

    private void monitorProgress(EntityPlayerSP player, Protocol.Move move) {
        double dist = distanceSquared(player, move.exit);
        if (dist + 0.0025 < bestDistanceSquared) { bestDistanceSquared = dist; noProgressTicks = 0; }
        else { noProgressTicks++; }
        int allowed;
        switch (move.kind) {
            case WALK: case DIAGONAL_WALK: allowed = 35; break;
            case SWIM: case CLIMB: allowed = 80; break;
            default: allowed = 60;
        }
        if (noProgressTicks > allowed) fail(move.kind + " made no progress");
    }

    private boolean moveReachedForPath(EntityPlayerSP player, Protocol.Move move) {
        switch (move.kind) {
            case WALK: case DIAGONAL_WALK:
                if (moveIndex + 1 < path.moves.size()) {
                    Protocol.Move next = path.moves.get(moveIndex + 1);
                    if (next.kind == Protocol.MovementKind.CLIMB && player.isOnLadder()) {
                        double dx = player.posX - next.entry.x;
                        double dz = player.posZ - next.entry.z;
                        if (dx * dx + dz * dz <= 0.25) return true;
                    }
                }
                // AABB-contact arrival: complete as soon as the bot's bounding box
                // is physically touching the target block's floor, even off-center.
                // Falls back to the point-distance check if the block has no solid
                // collision box (e.g. the target is air/non-collidable).
                return standingOnTargetBlock(player, move.exit)
                    || reached(player, move.exit, true, arrivalTolerance(move));
            case ASCEND: case GAP_JUMP: case PARKOUR_DIAGONAL: case NEO:
                return groundedInTargetBlock(player, move.exit);
            case DROP: case STRAIGHT_DOWN:
                return standingOnTargetBlock(player, move.exit)
                    || reached(player, move.exit, true, arrivalTolerance(move));
            default:
                return reached(player, move.exit, true, arrivalTolerance(move));
        }
    }

    // ── Static helpers (public where used externally) ──────────────

    static boolean allowsAutomaticArrival(Protocol.Move move) {
        switch (move.kind) {
            case ASCEND: case GAP_JUMP: case PARKOUR_DIAGONAL:
            case NEO: case BRIDGE: case TOWER: return false;
            default: return true;
        }
    }

    static boolean reached(EntityPlayerSP player, Protocol.Vec target, boolean requireGround, double hTol) {
        if (requireGround && !player.onGround) return false;
        return withinExit(player, target, hTol, 0.26);
    }

    static boolean groundedInTargetBlock(EntityPlayerSP player, Protocol.Vec target) {
        return player.onGround && floor(player.posX) == floor(target.x)
            && floor(player.posZ) == floor(target.z)
            && Math.abs(player.getEntityBoundingBox().minY - target.y) <= 0.26;
    }

    /**
     * AABB-contact arrival: true when the player's bounding box overlaps a
     * collision box of the block directly below the target position. This
     * completes a move as soon as the bot is physically standing on the target
     * block, even if it is off-center — matching the mineflayer reference's
     * contact-based completion. Gated by onGround and a vertical sanity check.
     * The no-collision guarantee is independent (enforced by the sim), so this
     * only decides WHEN to declare arrival, not WHETHER the move is safe.
     */
    static boolean standingOnTargetBlock(EntityPlayerSP player, Protocol.Vec target) {
        if (!player.onGround) return false;
        if (Math.abs(player.getEntityBoundingBox().minY - target.y) > 0.3) return false;
        WorldClient world = Minecraft.getMinecraft().theWorld;
        if (world == null) return false;
        // Block whose top surface the bot stands on = the block below exit.y.
        int bx = floor(target.x);
        int by = floor(target.y) - 1;
        int bz = floor(target.z);
        BlockPos pos = new BlockPos(bx, by, bz);
        IBlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        if (block == null || block == Blocks.air) return false;
        AxisAlignedBB collision = block.getCollisionBoundingBox(world, pos, state);
        if (collision == null) return false; // non-solid (e.g. flowers) — fall back to distance
        return player.getEntityBoundingBox().intersectsWith(collision);
    }

    static boolean withinExit(EntityPlayerSP player, Protocol.Vec target, double hTol, double vTol) {
        double dx = player.posX - target.x, dy = player.getEntityBoundingBox().minY - target.y, dz = player.posZ - target.z;
        return dx * dx + dz * dz <= hTol * hTol && Math.abs(dy) <= vTol;
    }

    static double arrivalTolerance(Protocol.Move move) {
        switch (move.kind) {
            case GAP_JUMP: case PARKOUR_DIAGONAL: return 0.55;
            case ASCEND: return 0.45;
            case DROP: case STRAIGHT_DOWN: return 0.35;
            case SWIM: case CLIMB: return 0.42;
            case BRIDGE: return 0.3;
            default: return 0.3;
        }
    }

    static int hardLimit(Protocol.Move move) {
        switch (move.kind) {
            case ASCEND: return 65;
            case GAP_JUMP: case PARKOUR_DIAGONAL: return 95;
            case NEO: return 145;
            case SWIM: return 110;
            case CLIMB: return 35 + Math.min(160, (int)Math.ceil(Math.abs(move.exit.y - move.entry.y) * 20.0));
            case DROP: case STRAIGHT_DOWN: {
                // The jump-clear executor may spend ticks turning, probing both
                // launches, and coasting to bleed speed before leaving the edge.
                // A merged DROP can also span horizontal distance (walk->drop
                // merge). Base 80 absorbs the pre-launch phase; scale by both
                // fall height and horizontal run so long merged drops have room.
                double fall = Math.abs(move.exit.y - move.entry.y);
                double hDist = Math.sqrt(
                    (move.exit.x - move.entry.x) * (move.exit.x - move.entry.x)
                    + (move.exit.z - move.entry.z) * (move.exit.z - move.entry.z));
                return 80 + Math.min(120, (int)Math.ceil(fall * 10.0))
                          + Math.min(160, (int)Math.ceil(hDist * 14.0));
            }
            case BRIDGE: return 75;
            case TOWER: return 110;
            // WALK/DIAGONAL_WALK may be merged into long straight segments by the
            // string-pull optimizer. The flat 55-tick limit was sized for a single
            // 1-block A* node; scale it by horizontal distance so a merged segment
            // is allowed the time it actually needs to traverse.
            case WALK: case DIAGONAL_WALK: {
                double hDist = Math.sqrt(
                    (move.exit.x - move.entry.x) * (move.exit.x - move.entry.x)
                    + (move.exit.z - move.entry.z) * (move.exit.z - move.entry.z));
                return Math.max(55, (int)Math.ceil(hDist * 14.0));
            }
            default: return 55;
        }
    }

    static int interactionBudget(Protocol.Move move) { return Math.min(16, move.actions.size()) * 285; }

    static float smoothTurnToward(float cur, float target, float maxRate) {
        float delta = net.minecraft.util.MathHelper.wrapAngleTo180_float(target - cur);
        if (Math.abs(delta) <= maxRate) return target;
        return cur + Math.signum(delta) * maxRate;
    }

    static float smoothTurnTowardPitch(float cur, float target, float maxRate) {
        float delta = net.minecraft.util.MathHelper.clamp_float(target, -90f, 90f) - cur;
        if (Math.abs(delta) <= maxRate) return target;
        return cur + Math.signum(delta) * maxRate;
    }

    public static String unsupportedControlState(boolean riding, boolean flying, boolean noClip) {
        if (riding) return "player is riding an entity";
        if (flying) return "player is flying";
        if (noClip) return "player is in spectator / no-clip";
        return null;
    }

    static String unsupportedSupportPhysics(WorldClient world, Protocol.Move move) {
        if (move.kind != Protocol.MovementKind.WALK && move.kind != Protocol.MovementKind.DIAGONAL_WALK
            && move.kind != Protocol.MovementKind.BRIDGE && move.kind != Protocol.MovementKind.TOWER
            && move.kind != Protocol.MovementKind.STRAIGHT_DOWN) return null;
        int bx = floor(move.entry.x), by = floor(move.entry.y) - 1, bz = floor(move.entry.z);
        if (!world.isBlockLoaded(new BlockPos(bx, by, bz))) return null;
        Block below = world.getBlockState(new BlockPos(bx, by, bz)).getBlock();
        if (below == Blocks.slime_block || below == Blocks.soul_sand)
            return "unsupported support physics: " + below.getLocalizedName();
        return null;
    }

    static boolean duringActionReady(Protocol.MovementKind kind, EntityPlayerSP player, Protocol.BlockAction action) {
        if (kind != Protocol.MovementKind.TOWER) return true;
        return !player.onGround && player.getEntityBoundingBox().minY >= action.pos.y + 1.001;
    }

    static double distanceSquared(EntityPlayerSP player, Protocol.Vec target) {
        double dx = player.posX - target.x;
        double dy = player.getEntityBoundingBox().minY - target.y;
        double dz = player.posZ - target.z;
        return dx * dx + dy * dy + dz * dz;
    }

    static boolean nearEntry(EntityPlayerSP player, Protocol.Vec entry, double hTol, double vTol) {
        double dx = player.posX - entry.x, dz = player.posZ - entry.z;
        return dx * dx + dz * dz <= hTol * hTol && Math.abs(player.getEntityBoundingBox().minY - entry.y) <= vTol;
    }

    static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; }

    // ── Listener ───────────────────────────────────────────────────

    public interface Listener {
        void onPathCompleted();
        void onPathFailed(String reason);
        default void onPathFailed(String reason, Protocol.Move failedMove) { onPathFailed(reason); }
        void onMoveChanged(int index);
    }
}
