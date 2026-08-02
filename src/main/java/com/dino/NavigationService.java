/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonObject
 *  net.minecraft.block.state.IBlockState
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.entity.player.EntityPlayer
 *  net.minecraft.util.BlockPos
 *  net.minecraft.world.chunk.Chunk
 */
package com.dino;

import com.google.gson.JsonObject;
import com.dino.ActionGeometry;
import com.dino.AvoidEdgeSet;
import com.dino.DinoPathMod;
import com.dino.GoalResolver;
import com.dino.NavigationProfile;
import com.dino.ScaffoldInventory;
import com.dino.bridge.PlannerBridge;
import com.dino.bridge.PlannerProcess;
import com.dino.exec.ClientInput;
import com.dino.exec.PathExecutor;
import com.dino.interaction.ServerBlockAckTracker;
import com.dino.post.OptimizationRegistry;
import com.dino.post.Optimizer;
import com.dino.post.SimStringPullOpt;
import com.dino.protocol.Protocol;
import com.dino.world.WorldStreamer;
import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockPos;
import net.minecraft.world.chunk.Chunk;

public final class NavigationService
implements PathExecutor.Listener {
    private static final int FALLBACK_PLANNER_PORT = 25570;
    private static final double PATH_START_TOLERANCE = 0.75;
    private static final double FOLLOW_STOP_DISTANCE = 2.25;
    private static final int MAX_TRANSIENT_NO_PATH_RETRIES = 4;
    private static final double PATH_GRID_EPSILON = 1.0E-7;
    private static final int MAX_PLANNED_MUTATIONS = 16;
    private static final int REQUIRED_GROUNDED_START_TICKS = 2;
    private static final int MAX_PLAN_START_DEFER_TICKS = 100;
    private static final int WORLD_CHURN_MESSAGE_INTERVAL_TICKS = 40;
    private final Minecraft minecraft;
    private final int plannerPort;
    private final PlannerBridge bridge;
    private final PlannerProcess plannerProcess;
    private final WorldStreamer streamer;
    private final PathExecutor executor;
    private final OptimizationRegistry optimizerRegistry;
    private final Optimizer optimizer;
    private final SimStringPullOpt simStringPullOpt;
    private final AvoidEdgeSet avoidEdges = new AvoidEdgeSet();
    private Mode mode = Mode.IDLE;
    private NavigationProfile profile = NavigationProfile.TRAVERSE;
    private Protocol.Vec goal;
    private Protocol.Vec requestedGotoGoal;
    private UUID followId;
    private String followName;
    private int followMissingTicks;
    private int clientTicks;
    private int gotoExecutionFailures;
    private int gotoNoPathRetries;
    private int nextPlanTick;
    private int groundedPlanStartTicks;
    private int lastGroundedPlanStartTick = Integer.MIN_VALUE;
    private int planStartDeferTicks;
    private int lastWorldChurnNoticeTick = Integer.MIN_VALUE;
    private boolean requestPending;
    private boolean plannerReady;
    private long requestCounter;
    private long stateSequence;
    private long activeRequestId = -1L;
    private long expectedEpoch;
    private long expectedRevision;
    private long expectedStateSequence;
    private Protocol.Vec expectedStart;
    private boolean expectedOnGround;
    private boolean expectedInWater;
    private boolean expectedInLava;
    private boolean expectedOnClimbable;
    private Protocol.Options expectedOptions = Protocol.Options.DEFAULT;
    private Protocol.Path renderedPath;

    public NavigationService(Minecraft minecraft) {
        this.minecraft = minecraft;
        this.plannerPort = NavigationService.selectPlannerPort();
        this.bridge = new PlannerBridge("127.0.0.1", this.plannerPort);
        this.plannerProcess = new PlannerProcess(new File(minecraft.mcDataDir.getAbsolutePath()));
        this.streamer = new WorldStreamer(this.bridge);
        ClientInput input = new ClientInput(minecraft);
        this.executor = new PathExecutor(minecraft, input, this);

        // Post-optimizer system. NOTE: LandStraightAheadOpt and DropDownOpt were
        // removed — they merged WALK/DIAGONAL/DROP nodes with NO clearance check,
        // re-merging segments the brain's stringPull had deliberately split at
        // obstacles (proven by diag logs: a 27-block merge straight through a
        // wall). The brain's stringPull now does clearance-aware geometric merging,
        // and SimStringPullOpt validates with physics, so the registry-based
        // optimizers are redundant and unsafe. The registry is kept empty for now;
        // if a future optimizer needs adding, give it a clearance/sim check.
        this.optimizerRegistry = new OptimizationRegistry();
        this.optimizer = new Optimizer(optimizerRegistry);
        this.simStringPullOpt = new SimStringPullOpt(executor.getSimulator());
    }

    public void start() {
        this.plannerProcess.start(this.plannerPort);
        this.bridge.start();
    }

    public void shutdown() {
        this.cancelInternal(false, false);
        ServerBlockAckTracker.GLOBAL.reset();
        this.bridge.close();
        this.plannerProcess.stop();
    }

    public void tickStart() {
        ++this.clientTicks;
        this.handleBridgeEvents();
        if (this.clientTicks % 100 == 0 && !this.bridge.isConnected()) {
            this.plannerProcess.start(this.plannerPort);
        }
        if (this.minecraft.currentScreen != null) {
            this.executor.pause();
        } else {
            this.executor.tick();
        }
    }

    public void tickEnd() {
        this.streamer.tick(this.minecraft, this.activeRequestId >= 0L);
        if (this.minecraft.theWorld == null || this.minecraft.thePlayer == null) {
            return;
        }
        if (this.mode == Mode.FOLLOW) {
            this.tickFollow();
        }
        if (this.requestPending && this.clientTicks >= this.nextPlanTick && this.plannerReady && this.streamer.hasPlanningSeed() && !this.executor.isAtomicMovementActive()) {
            this.requestPlan();
        }
    }

    public void goTo(int x, int y, int z) {
        if (!this.hasPlayer()) {
            DinoPathMod.message("Join a world before using /goto.");
            return;
        }
        String controlRejection = PathExecutor.unsupportedControlState(this.minecraft.thePlayer.ridingEntity != null, this.minecraft.thePlayer.capabilities.isFlying, this.minecraft.thePlayer.noClip);
        if (controlRejection != null) {
            DinoPathMod.message("Cannot start: " + controlRejection + ".");
            return;
        }
        String rejection = NavigationService.goalRejection(x, y, z, this.minecraft.thePlayer.posX, this.minecraft.thePlayer.posZ);
        if (rejection != null) {
            DinoPathMod.message(rejection);
            return;
        }
        int resolvedY = GoalResolver.resolveY(this.minecraft.theWorld, x, y, z);
        String resolvedRejection = NavigationService.goalRejection(x, resolvedY, z, this.minecraft.thePlayer.posX, this.minecraft.thePlayer.posZ);
        if (resolvedRejection != null) {
            DinoPathMod.message(resolvedRejection);
            return;
        }
        this.cancelInternal(true, false);
        this.avoidEdges.clear();
        this.mode = Mode.GOTO;
        this.requestedGotoGoal = new Protocol.Vec(x, y, z);
        this.goal = new Protocol.Vec(x, resolvedY, z);
        this.requestPending = true;
        this.gotoExecutionFailures = 0;
        this.gotoNoPathRetries = 0;
        this.streamer.refreshGoal(this.goal);
        this.nextPlanTick = this.clientTicks;
        if (resolvedY == y + 1) {
            DinoPathMod.message("Planning to " + x + " " + resolvedY + " " + z + " (standing on top of requested block " + x + " " + y + " " + z + ").");
        } else if (resolvedY != y) {
            DinoPathMod.message("Planning to " + x + " " + resolvedY + " " + z + " (nearest clear standable surface to requested Y " + y + ").");
        } else {
            DinoPathMod.message("Planning to " + x + " " + y + " " + z + ".");
        }
    }

    public boolean follow(String playerName) {
        String controlRejection;
        if (this.minecraft.thePlayer != null && (controlRejection = PathExecutor.unsupportedControlState(this.minecraft.thePlayer.ridingEntity != null, this.minecraft.thePlayer.capabilities.isFlying, this.minecraft.thePlayer.noClip)) != null) {
            DinoPathMod.message("Cannot start: " + controlRejection + ".");
            return false;
        }
        EntityPlayer target = this.findPlayerByName(playerName);
        if (target == null || target == this.minecraft.thePlayer) {
            return false;
        }
        this.cancelInternal(true, false);
        this.avoidEdges.clear();
        this.mode = Mode.FOLLOW;
        this.followId = target.getUniqueID();
        this.followName = target.getName();
        this.followMissingTicks = 0;
        this.updateFollowGoal(target);
        this.requestPending = true;
        this.nextPlanTick = this.clientTicks;
        DinoPathMod.message("Following " + this.followName + ".");
        return true;
    }

    public void setProfile(NavigationProfile nextProfile) {
        if (nextProfile == null) {
            throw new IllegalArgumentException("navigation profile is required");
        }
        if (this.profile == nextProfile) {
            DinoPathMod.message(this.profileDescription());
            return;
        }
        this.cancelInternal(true, true);
        this.avoidEdges.clear();
        this.profile = nextProfile;
        if (this.profile == NavigationProfile.BUILD) {
            DinoPathMod.message("Build mode enabled: /goto may break blocks and place dirt or cobblestone. /follow never changes blocks.");
        } else {
            DinoPathMod.message(this.profileDescription());
        }
    }

    public String profileDescription() {
        switch (this.profile) {
            case BASIC: {
                return "Path mode basic: walking, steps, drops, and short gap jumps.";
            }
            case BUILD: {
                return "Path mode build: traversal plus opt-in breaking, placing, bridging, and towering with hotbar dirt/cobblestone.";
            }
        }
        return "Path mode traverse: parkour, Neo, swimming, and climbing; world changes are disabled.";
    }

    public void cancelByUser() {
        boolean hadNavigation = this.mode != Mode.IDLE || this.executor.isActive() || this.activeRequestId >= 0L;
        this.cancelInternal(true, true);
        DinoPathMod.message(hadNavigation ? "Navigation canceled." : "Nothing is being navigated.");
    }

    public void onWorldUnload() {
        this.cancelInternal(true, false);
        this.avoidEdges.clear();
        ServerBlockAckTracker.GLOBAL.reset();
        if (this.profile == NavigationProfile.BUILD) {
            this.profile = NavigationProfile.TRAVERSE;
        }
    }

    public void onChunkLoad(WorldClient world, Chunk chunk) {
        this.streamer.onChunkLoad(world, chunk);
    }

    public void onChunkUnload(WorldClient world, Chunk chunk) {
        this.streamer.onChunkUnload(world, chunk);
    }

    public void onChunkDataApplied(WorldClient world, int chunkX, int chunkZ, int sectionMask, boolean fullChunk) {
        this.streamer.onChunkDataApplied(world, chunkX, chunkZ, sectionMask, fullChunk);
    }

    public void onBlockChanged(WorldClient world, BlockPos position, IBlockState state) {
        this.streamer.onBlockChanged(world, position, state, this.activeRequestId >= 0L);
    }

    public Protocol.Path renderedPath() {
        return this.renderedPath;
    }

    public int renderedMoveIndex() {
        return this.executor.moveIndex();
    }

    boolean isExecutingPath() {
        return this.executor.isActive();
    }

    @Override
    public void onPathCompleted() {
        this.renderedPath = null;
        this.activeRequestId = -1L;
        if (this.mode == Mode.GOTO) {
            if (!this.playerAtGoal()) {
                this.onPathFailed("final movement ended outside the requested goal");
                return;
            }
            this.mode = Mode.IDLE;
            this.goal = null;
            this.requestedGotoGoal = null;
            DinoPathMod.message("Arrived.");
        } else if (this.mode == Mode.FOLLOW) {
            this.resetPlanStartDeferral();
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + 5;
        }
    }

    @Override
    public void onPathFailed(String reason) {
        this.onPathFailed(reason, null);
    }

    @Override
    public void onPathFailed(String reason, Protocol.Move failedMove) {
        this.renderedPath = null;
        this.activeRequestId = -1L;
        if (this.mode == Mode.IDLE) {
            return;
        }
        this.resetPlanStartDeferral();
        if (NavigationService.shouldBlacklistFailedMove(failedMove)) {
            this.avoidEdges.add(ActionGeometry.canonicalAvoid(failedMove));
        }
        if (this.mode == Mode.GOTO) {
            ++this.gotoExecutionFailures;
            if (this.gotoExecutionFailures >= 3) {
                this.mode = Mode.IDLE;
                this.goal = null;
                this.requestedGotoGoal = null;
                this.requestPending = false;
                DinoPathMod.message("Stopped after three execution failures: " + reason + ".");
                return;
            }
        }
        this.requestPending = true;
        this.nextPlanTick = this.clientTicks + (this.mode == Mode.FOLLOW ? 5 : 10);
        DinoPathMod.message("Replanning: " + reason + ".");
    }

    static boolean shouldBlacklistFailedMove(Protocol.Move move) {
        return move != null && move.kind != Protocol.MovementKind.NEO;
    }

    @Override
    public void onMoveChanged(int index) {
    }

    private void handleBridgeEvents() {
        List<PlannerBridge.Event> events = this.bridge.drainEvents(128);
        for (PlannerBridge.Event event : events) {
            switch (event.type) {
                case CONNECTED: {
                    this.plannerReady = false;
                    this.bridge.send(Protocol.hello());
                    break;
                }
                case DISCONNECTED: {
                    this.plannerReady = false;
                    this.streamer.plannerDisconnected();
                    this.executor.cancel();
                    this.renderedPath = null;
                    this.activeRequestId = -1L;
                    if (this.mode == Mode.IDLE) break;
                    this.resetPlanStartDeferral();
                    this.requestPending = true;
                    this.nextPlanTick = this.clientTicks + 20;
                    break;
                }
                case MALFORMED: {
                    DinoPathMod.message("Planner protocol error: " + event.detail);
                    break;
                }
                case MESSAGE: {
                    this.handlePlannerMessage(event.message);
                    break;
                }
            }
        }
    }

    private void handlePlannerMessage(JsonObject message) {
        try {
            String type = Protocol.type(message);
            if ("ready".equals(type)) {
                Protocol.validateReady(message);
                this.plannerReady = true;
                this.streamer.plannerReady();
                if (this.goal != null) {
                    this.streamer.prepareGoal(this.goal);
                }
                if (this.mode != Mode.IDLE) {
                    this.requestPending = true;
                }
            } else if ("path".equals(type)) {
                this.acceptPath(Protocol.decodePath(message));
            } else if ("status".equals(type)) {
                this.handleStatus(Protocol.decodeStatus(message));
            }
        }
        catch (Protocol.ProtocolException error) {
            DinoPathMod.message("Rejected planner message: " + error.getMessage());
        }
    }

    private void acceptPath(Protocol.Path path) {
        if (this.activeRequestId < 0L || path.requestId != this.activeRequestId) {
            return;
        }
        if (path.epoch != this.expectedEpoch || path.worldRevision != this.expectedRevision || path.stateSequence != this.expectedStateSequence) {
            this.scheduleStaleReplan("planner returned stale identifiers");
            return;
        }
        if (this.streamer.epoch() != this.expectedEpoch || this.streamer.revision() != this.expectedRevision) {
            this.scheduleStaleReplan("world changed during planning");
            return;
        }
        if (this.expectedStart == null || path.start.distanceSquared(this.expectedStart) > 0.0625) {
            this.scheduleStaleReplan("planner start did not match the sampled player state");
            return;
        }
        if (this.goal == null || path.goal.distanceSquared(this.goal) > 0.0625) {
            this.scheduleStaleReplan("planner goal did not match the active goal");
            return;
        }
        EntityPlayerSP player = this.minecraft.thePlayer;
        if (player == null || !NavigationService.playerNearStart(path.start, player)) {
            this.scheduleStaleReplan("player moved while planning");
            return;
        }
        if (!NavigationService.samePlanStartContext(this.expectedOnGround, this.expectedInWater, this.expectedInLava, this.expectedOnClimbable, player.onGround, player.isInWater(), player.isInLava(), player.isOnLadder())) {
            this.scheduleStaleReplan("player support state changed while planning");
            return;
        }
        String envelopeRejection = NavigationService.pathEnvelopeRejection(path, this.expectedStart);
        if (envelopeRejection != null) {
            this.rejectPlannerPath(envelopeRejection);
            return;
        }
        String capabilityRejection = NavigationService.pathCapabilityRejection(path, this.expectedOptions);
        if (capabilityRejection != null) {
            this.rejectPlannerPath(capabilityRejection);
            return;
        }
        this.gotoNoPathRetries = 0;
        this.activeRequestId = -1L;

        // [DIAG] log the raw brain-emitted path (before any optimization)
        DinoPathMod.message("[diag] RAW brain path (" + path.moves.size() + " moves):");
        for (int di = 0; di < path.moves.size(); di++) {
            Protocol.Move dm = path.moves.get(di);
            DinoPathMod.message("[diag]   raw[" + di + "] " + dm.kind
                + " e=(" + fmt(dm.entry.x) + "," + fmt(dm.entry.y) + "," + fmt(dm.entry.z) + ")"
                + " x=(" + fmt(dm.exit.x) + "," + fmt(dm.exit.y) + "," + fmt(dm.exit.z) + ")");
        }

        // Run post-optimizers before execution
        optimizer.loadPath(path.moves);
        java.util.List<Protocol.Move> optimizedMoves = optimizer.optimize();

        // [DIAG] log the sim-optimized path
        if (optimizedMoves != null && !optimizedMoves.isEmpty()) {
            optimizedMoves = simStringPullOpt.simplify(optimizedMoves,
                this.minecraft.theWorld, this.minecraft.thePlayer);
        }
        if (optimizedMoves != null) {
            DinoPathMod.message("[diag] SIM-opt path (" + optimizedMoves.size() + " moves):");
            for (int di = 0; di < optimizedMoves.size(); di++) {
                Protocol.Move dm = optimizedMoves.get(di);
                DinoPathMod.message("[diag]   sim[" + di + "] " + dm.kind
                    + " e=(" + fmt(dm.entry.x) + "," + fmt(dm.entry.y) + "," + fmt(dm.entry.z) + ")"
                    + " x=(" + fmt(dm.exit.x) + "," + fmt(dm.exit.y) + "," + fmt(dm.exit.z) + ")");
            }
        }
        Protocol.Path optimized = optimizedMoves != null
            ? Protocol.Path.create(path.requestId, path.epoch, path.worldRevision,
                path.stateSequence, path.start, path.goal, optimizedMoves)
            : null;

        // Render the OPTIMIZED path so the ESP reflects what the executor runs,
        // not the raw A* nodes that were merged by the optimizers.
        Protocol.Path pathToExecute = optimized != null ? optimized : path;
        this.renderedPath = pathToExecute;

        if (!this.executor.start(pathToExecute, this.expectedOptions)) {
            this.renderedPath = null;
            this.scheduleStaleReplan("path no longer begins at the player");
        }
    }

    private void handleStatus(Protocol.Status status) {
        boolean retryNoPath;
        if (status.requestId == null || this.activeRequestId < 0L || status.requestId != this.activeRequestId) {
            return;
        }
        if (status.epoch != null && status.epoch != this.expectedEpoch) {
            return;
        }
        this.activeRequestId = -1L;
        if ("ARRIVED".equals(status.status)) {
            if (!this.playerAtGoal()) {
                this.scheduleStaleReplan("arrived response no longer matches the live player");
                return;
            }
            this.executor.cancel();
            this.renderedPath = null;
            if (this.mode == Mode.GOTO) {
                this.mode = Mode.IDLE;
                this.goal = null;
                this.requestedGotoGoal = null;
                DinoPathMod.message("Arrived.");
            }
            return;
        }
        if ("CANCELED".equals(status.status)) {
            return;
        }
        if ("STALE_WORLD".equals(status.status) || "STALE_STATE".equals(status.status)) {
            this.scheduleStaleReplan(status.detail.isEmpty() ? status.status.toLowerCase(Locale.ROOT) : status.detail);
            return;
        }
        boolean transientInvalidStart = "INVALID_REQUEST".equals(status.status) && "INVALID_START".equals(status.reason) && this.mode == Mode.GOTO && this.gotoNoPathRetries < 4;
        boolean transientGotoNoPath = "NO_PATH".equals(status.status) && "SEARCH_EXHAUSTED".equals(status.reason) && this.mode == Mode.GOTO && this.gotoNoPathRetries < 4;
        boolean staleGoalSurface = NavigationService.shouldRefreshGoalSurface(status.status, status.reason, this.mode == Mode.GOTO, this.gotoNoPathRetries);
        if (transientInvalidStart || transientGotoNoPath || staleGoalSurface) {
            ++this.gotoNoPathRetries;
        }
        if (staleGoalSurface) {
            this.streamer.refreshGoal(this.goal);
        }
        retryNoPath = "NO_PATH".equals(status.status) && (transientGotoNoPath || staleGoalSurface || NavigationService.shouldRetryNoPath(status.reason, this.streamer.isStreaming(), this.mode == Mode.FOLLOW));
        if (transientInvalidStart || retryNoPath) {
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + (this.mode == Mode.FOLLOW ? 20 : 10);
            return;
        }
        if (this.mode == Mode.FOLLOW) {
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + 20;
        } else {
            this.mode = Mode.IDLE;
            this.goal = null;
            this.requestedGotoGoal = null;
            this.requestPending = false;
        }
        String detail = status.detail.isEmpty() ? status.status : status.detail;
        DinoPathMod.message("Planner: " + detail + ".");
    }

    private void requestPlan() {
        boolean dryStart;
        EntityPlayerSP player = this.minecraft.thePlayer;
        if (player == null || this.mode == Mode.IDLE) {
            this.requestPending = false;
            return;
        }
        this.refreshGotoGoal();
        if (this.goal == null) {
            this.requestPending = false;
            return;
        }
        boolean onGround = player.onGround;
        boolean inWater = player.isInWater();
        boolean inLava = player.isInLava();
        boolean onClimbable = player.isOnLadder();
        boolean bl = dryStart = !inWater && !inLava && !onClimbable;
        if (dryStart && onGround) {
            this.groundedPlanStartTicks = this.lastGroundedPlanStartTick == this.clientTicks - 1 ? this.groundedPlanStartTicks + 1 : 1;
            this.lastGroundedPlanStartTick = this.clientTicks;
        } else {
            this.groundedPlanStartTicks = 0;
            this.lastGroundedPlanStartTick = Integer.MIN_VALUE;
        }
        if (NavigationService.shouldWaitForStablePlanStart(onGround, inWater, inLava, onClimbable, this.groundedPlanStartTicks)) {
            this.deferPlanStartUntilStable();
            return;
        }
        this.streamer.prepareGoal(this.goal);
        if (this.streamer.hasAuthoritativePending() || this.streamer.hasDeferredBlockUpdates() || this.streamer.hasPreparedGoalPending()) {
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + 1;
            return;
        }
        long replacedRequestId = this.activeRequestId;
        this.activeRequestId = -1L;
        if (replacedRequestId >= 0L) {
            this.bridge.send(Protocol.cancel(replacedRequestId));
        }
        this.executor.cancel();
        this.renderedPath = null;
        this.requestCounter = NavigationService.nextSafeCounter(this.requestCounter);
        this.stateSequence = NavigationService.nextSafeCounter(this.stateSequence);
        long requestId = this.requestCounter;
        long sequence = this.stateSequence;
        Protocol.Vec position = new Protocol.Vec(player.posX, player.posY, player.posZ);
        Protocol.Vec velocity = new Protocol.Vec(player.motionX, player.motionY, player.motionZ);
        long epoch = this.streamer.epoch();
        long revision = this.streamer.revision();
        ScaffoldInventory.Snapshot scaffolds = ScaffoldInventory.scan(player);
        Protocol.Options options = this.profile.options(scaffolds.count, scaffolds.stateId, this.mode == Mode.FOLLOW);
        JsonObject state = Protocol.state(epoch, revision, sequence, position, velocity, player.rotationYaw, player.rotationPitch, onGround, inWater, player.getFoodStats().getFoodLevel(), player.getHealth(), Math.max(0, Math.min(300, player.getAir())), inLava, onClimbable);
        if (!this.bridge.send(state) || !this.bridge.send(Protocol.goTo(requestId, epoch, revision, sequence, this.goal, options, this.avoidEdges.snapshot()))) {
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + 20;
            return;
        }
        this.activeRequestId = requestId;
        this.expectedEpoch = epoch;
        this.expectedRevision = revision;
        this.expectedStateSequence = sequence;
        this.expectedStart = position;
        this.expectedOnGround = onGround;
        this.expectedInWater = inWater;
        this.expectedInLava = inLava;
        this.expectedOnClimbable = onClimbable;
        this.expectedOptions = options;
        this.requestPending = false;
        this.resetPlanStartDeferral();
    }

    static boolean shouldDeferPlanStart(boolean onGround, boolean inWater, boolean inLava, boolean onClimbable) {
        return !onGround && !inWater && !inLava && !onClimbable;
    }

    static boolean shouldWaitForStablePlanStart(boolean onGround, boolean inWater, boolean inLava, boolean onClimbable, int groundedTicks) {
        if (NavigationService.shouldDeferPlanStart(onGround, inWater, inLava, onClimbable)) {
            return true;
        }
        boolean dryStart = !inWater && !inLava && !onClimbable;
        return dryStart && groundedTicks < 2;
    }

    static boolean samePlanStartContext(boolean expectedGround, boolean expectedWater, boolean expectedLava, boolean expectedClimbable, boolean liveGround, boolean liveWater, boolean liveLava, boolean liveClimbable) {
        return expectedGround == liveGround && expectedWater == liveWater && expectedLava == liveLava && expectedClimbable == liveClimbable;
    }

    static int nextPlanStartDeferTicks(int current) {
        return current >= 100 ? 100 : current + 1;
    }

    static boolean shouldDeferAutomaticStop(boolean atomicMovement, boolean onGround, boolean inWater, boolean inLava, boolean onClimbable) {
        return atomicMovement || NavigationService.shouldDeferPlanStart(onGround, inWater, inLava, onClimbable);
    }

    static String pathCapabilityRejection(Protocol.Path path, Protocol.Options options) {
        int placements = 0;
        int mutationActions = 0;
        for (Protocol.Move move : path.moves) {
            switch (move.kind) {
                case GAP_JUMP: {
                    int dx = Math.abs(NavigationService.floor(move.exit.x) - NavigationService.floor(move.entry.x));
                    int dz = Math.abs(NavigationService.floor(move.exit.z) - NavigationService.floor(move.entry.z));
                    if (dx + dz <= 2 || options.allowParkour) break;
                    return "planner returned extended parkour while parkour is disabled";
                }
                case PARKOUR_DIAGONAL: {
                    if (options.allowParkour) break;
                    return "planner returned diagonal parkour while parkour is disabled";
                }
                case NEO: {
                    if (options.allowNeo) break;
                    return "planner returned Neo movement while Neo is disabled";
                }
                case SWIM: {
                    if (options.allowSwim) break;
                    return "planner returned swimming while swimming is disabled";
                }
                case CLIMB: {
                    if (options.allowClimb) break;
                    return "planner returned climbing while climbing is disabled";
                }
                case STRAIGHT_DOWN: {
                    if (options.allowBreak) break;
                    return "planner returned straight-down mining while breaking is disabled";
                }
                case BRIDGE: {
                    if (options.allowBridge && options.allowPlace) break;
                    return "planner returned bridging while bridging is disabled";
                }
                case TOWER: {
                    if (options.allowTower && options.allowPlace) break;
                    return "planner returned towering while towering is disabled";
                }
                case WALK: 
                case DIAGONAL_WALK: 
                case ASCEND: 
                case DROP: {
                    break;
                }
                default: {
                    return "planner returned an unknown movement capability";
                }
            }
            boolean movePlaces = false;
            int moveBreaks = 0;
            Protocol.Vec previousBreak = null;
            if ((mutationActions += move.actions.size()) > 16) {
                return "planner returned more than 16 world mutations";
            }
            for (Protocol.BlockAction action : move.actions) {
                if (action.kind == Protocol.ActionKind.BREAK) {
                    if (!options.allowBreak) {
                        return "planner returned breaking while breaking is disabled";
                    }
                    if (move.kind != Protocol.MovementKind.WALK && move.kind != Protocol.MovementKind.DIAGONAL_WALK && move.kind != Protocol.MovementKind.STRAIGHT_DOWN) {
                        return "planner returned breaking on an unsupported movement";
                    }
                    ++moveBreaks;
                    if (action.expectedStateId == 0 || action.resultStateId != 0) {
                        return "planner returned an invalid break transition";
                    }
                    if (action.phase != Protocol.ActionPhase.BEFORE) {
                        return "planner returned a break outside the BEFORE phase";
                    }
                    if (!ActionGeometry.breakIntersectsMovement(move, action.pos)) {
                        return "planner returned a break outside the movement corridor";
                    }
                    if (previousBreak != null && (action.pos.y > previousBreak.y || action.pos.y == previousBreak.y && action.pos.x < previousBreak.x || action.pos.y == previousBreak.y && action.pos.x == previousBreak.x && action.pos.z < previousBreak.z)) {
                        return "planner returned break actions outside upper-first deterministic order";
                    }
                    previousBreak = action.pos;
                    continue;
                }
                if (action.kind != Protocol.ActionKind.PLACE) continue;
                if (!options.allowPlace) {
                    return "planner returned placement while placement is disabled";
                }
                if (options.scaffoldStateId == 0 || action.expectedStateId != 0 || action.resultStateId != options.scaffoldStateId) {
                    return "planner returned a different scaffold state than authorized";
                }
                if (!ActionGeometry.isPlacementForMovement(move, action.pos)) {
                    return "planner returned placement outside its build support";
                }
                if (move.kind == Protocol.MovementKind.BRIDGE && action.phase != Protocol.ActionPhase.BEFORE) {
                    return "bridge placement must run in the BEFORE phase";
                }
                if (move.kind == Protocol.MovementKind.TOWER && action.phase != Protocol.ActionPhase.DURING) {
                    return "tower placement must run in the DURING phase";
                }
                ++placements;
                movePlaces = true;
            }
            if (moveBreaks > 2) {
                return "planner returned more than two local breaks in one movement";
            }
            if (move.kind == Protocol.MovementKind.STRAIGHT_DOWN && (moveBreaks != 1 || move.actions.size() != 1)) {
                return "straight-down mining requires exactly one local break";
            }
            if (!(move.kind != Protocol.MovementKind.BRIDGE && move.kind != Protocol.MovementKind.TOWER || movePlaces)) {
                return "planner returned a build movement without a placement action";
            }
            if (move.kind != Protocol.MovementKind.BRIDGE && move.kind != Protocol.MovementKind.TOWER || move.actions.size() == 1) continue;
            return "build movement must contain exactly one local placement";
        }
        if (placements > options.scaffoldCount) {
            return "planner returned more placements than the sampled hotbar budget";
        }
        return null;
    }

    static String pathEnvelopeRejection(Protocol.Path path, Protocol.Vec sampledStart) {
        if (path == null || sampledStart == null || path.moves.isEmpty()) {
            return "planner returned an incomplete path envelope";
        }
        if (!NavigationService.isIntegralGoal(path.goal)) {
            return "planner returned a non-integral or out-of-bounds goal";
        }
        if (!NavigationService.isLegalFootPosition(path.start)) {
            return "planner returned an out-of-bounds path start";
        }
        for (Protocol.Move move : path.moves) {
            if (!NavigationService.isLegalFootPosition(move.entry) || !NavigationService.isLegalFootPosition(move.exit)) {
                return "planner returned an out-of-bounds movement endpoint";
            }
            if (NavigationService.isCenteredQuantizedEndpoint(move.exit)) continue;
            return "planner returned a movement exit outside the node grid";
        }
        Protocol.Vec finalExit = path.moves.get((int)(path.moves.size() - 1)).exit;
        if (NavigationService.floor(finalExit.x) != (int)path.goal.x || NavigationService.floor(finalExit.y) != (int)path.goal.y || NavigationService.floor(finalExit.z) != (int)path.goal.z) {
            return "planner path does not terminate at its claimed goal";
        }
        return null;
    }

    private static boolean isIntegralGoal(Protocol.Vec value) {
        return value != null && value.x == Math.rint(value.x) && value.y == Math.rint(value.y) && value.z == Math.rint(value.z) && value.x >= -3.0E7 && value.x <= 3.0E7 && value.z >= -3.0E7 && value.z <= 3.0E7 && value.y >= 0.0 && value.y <= 255.0;
    }

    private static boolean isLegalFootPosition(Protocol.Vec value) {
        return value != null && value.x >= -3.0E7 && value.x < 3.0000001E7 && value.z >= -3.0E7 && value.z < 3.0000001E7 && value.y >= 0.0 && value.y <= 255.0;
    }

    private static boolean isCenteredQuantizedEndpoint(Protocol.Vec value) {
        int blockX = NavigationService.floor(value.x);
        int blockZ = NavigationService.floor(value.z);
        return Math.abs(value.x - ((double)blockX + 0.5)) <= 1.0E-7 && Math.abs(value.z - ((double)blockZ + 0.5)) <= 1.0E-7 && Math.abs(value.y * 16.0 - Math.rint(value.y * 16.0)) <= 1.0E-7;
    }

    private void rejectPlannerPath(String reason) {
        this.activeRequestId = -1L;
        this.requestPending = false;
        this.executor.cancel();
        this.renderedPath = null;
        this.mode = Mode.IDLE;
        this.goal = null;
        this.requestedGotoGoal = null;
        this.followId = null;
        this.followName = null;
        this.avoidEdges.clear();
        DinoPathMod.message("Rejected planner path: " + reason + ".");
    }

    static boolean shouldRefreshGoalSurface(String status, String reason, boolean goingTo, int retries) {
        return "NO_PATH".equals(status) && "GOAL_UNSTANDABLE".equals(reason) && goingTo && retries == 0;
    }

    static boolean shouldRetryNoPath(String reason, boolean snapshotStreaming, boolean following) {
        if (following) {
            return true;
        }
        return snapshotStreaming && ("GOAL_UNLOADED".equals(reason) || "SEARCH_EXHAUSTED".equals(reason));
    }

    static String goalRejection(int x, int y, int z, double playerX, double playerZ) {
        if (x < -30000000 || x > 30000000 || z < -30000000 || z > 30000000) {
            return "X and Z must be within Minecraft's \u00b130,000,000 world border.";
        }
        if (y < 0 || y > 255) {
            return "Y must be between 0 and 255.";
        }
        return null;
    }

    private void tickFollow() {
        if (this.clientTicks % 5 != 0) {
            return;
        }
        EntityPlayer target = this.findPlayerById(this.followId);
        if (target == null) {
            this.followMissingTicks += 5;
            if (this.followMissingTicks >= 100) {
                String missingName = this.followName;
                this.cancelInternal(true, false);
                DinoPathMod.message("Stopped following " + missingName + ": player left view.");
            }
            return;
        }
        this.followMissingTicks = 0;
        EntityPlayerSP player = this.minecraft.thePlayer;
        double dx = target.posX - player.posX;
        double dy = target.posY - player.posY;
        double dz = target.posZ - player.posZ;
        if (dx * dx + dy * dy + dz * dz <= 5.0625) {
            if (NavigationService.shouldDeferAutomaticStop(this.executor.isAtomicMovementActive(), player.onGround, player.isInWater(), player.isInLava(), player.isOnLadder())) {
                this.requestPending = false;
                if (this.activeRequestId >= 0L) {
                    this.bridge.send(Protocol.cancel(this.activeRequestId));
                    this.activeRequestId = -1L;
                }
                this.resetPlanStartDeferral();
                return;
            }
            this.executor.cancel();
            this.renderedPath = null;
            this.resetPlanStartDeferral();
            if (this.activeRequestId >= 0L) {
                this.bridge.send(Protocol.cancel(this.activeRequestId));
                this.activeRequestId = -1L;
            }
            this.requestPending = false;
            return;
        }
        Protocol.Vec sampled = NavigationService.blockGoal(target);
        if (this.goal == null || sampled.horizontalDistanceSquared(this.goal) >= 1.0 || Math.abs(sampled.y - this.goal.y) >= 1.0) {
            this.goal = sampled;
            this.streamer.prepareGoal(this.goal);
            if (!this.requestPending) {
                this.nextPlanTick = this.clientTicks + 5;
            }
            this.requestPending = true;
        } else if (!this.executor.isActive() && this.activeRequestId < 0L) {
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + 5;
        }
    }

    private void updateFollowGoal(EntityPlayer target) {
        this.goal = NavigationService.blockGoal(target);
        this.streamer.prepareGoal(this.goal);
    }

    private void refreshGotoGoal() {
        if (this.mode != Mode.GOTO || this.requestedGotoGoal == null || this.minecraft.theWorld == null) {
            return;
        }
        int x = NavigationService.floor(this.requestedGotoGoal.x);
        int y = NavigationService.floor(this.requestedGotoGoal.y);
        int z = NavigationService.floor(this.requestedGotoGoal.z);
        int resolvedY = GoalResolver.resolveY(this.minecraft.theWorld, x, y, z);
        this.goal = new Protocol.Vec(x, resolvedY, z);
    }

    private static Protocol.Vec blockGoal(EntityPlayer target) {
        return new Protocol.Vec(NavigationService.floor(target.posX), NavigationService.floor(target.posY), NavigationService.floor(target.posZ));
    }

    private void scheduleStaleReplan(String reason) {
        this.activeRequestId = -1L;
        this.executor.cancel();
        this.renderedPath = null;
        if (this.mode != Mode.IDLE) {
            this.resetPlanStartDeferral();
            this.requestPending = true;
            this.nextPlanTick = this.clientTicks + 5;
        }
        if (NavigationService.shouldAnnounceStaleReplan(reason, this.clientTicks, this.lastWorldChurnNoticeTick)) {
            DinoPathMod.message("Replanning: " + reason + ".");
            if (NavigationService.isWorldChurnReason(reason)) {
                this.lastWorldChurnNoticeTick = this.clientTicks;
            }
        }
    }

    static boolean shouldAnnounceStaleReplan(String reason, int tick, int lastTick) {
        return !NavigationService.isWorldChurnReason(reason) || lastTick == Integer.MIN_VALUE || tick - lastTick >= 40;
    }

    private static boolean isWorldChurnReason(String reason) {
        return reason != null && (reason.contains("update invalidated the request") || reason.contains("replacement invalidated the request") || reason.contains("world changed during planning"));
    }

    private void cancelInternal(boolean notifyPlanner, boolean clearMode) {
        if (notifyPlanner && this.activeRequestId >= 0L) {
            this.bridge.send(Protocol.cancel(this.activeRequestId));
        }
        this.activeRequestId = -1L;
        this.requestPending = false;
        this.resetPlanStartDeferral();
        this.expectedStart = null;
        this.renderedPath = null;
        this.executor.cancel();
        if (clearMode || this.mode != Mode.IDLE) {
            this.mode = Mode.IDLE;
            this.goal = null;
            this.requestedGotoGoal = null;
            this.followId = null;
            this.followName = null;
            this.followMissingTicks = 0;
        }
    }

    private void deferPlanStartUntilStable() {
        this.planStartDeferTicks = NavigationService.nextPlanStartDeferTicks(this.planStartDeferTicks);
        if (this.planStartDeferTicks >= 100) {
            this.cancelInternal(true, true);
            this.avoidEdges.clear();
            DinoPathMod.message("Stopped: could not find a stable planning start within 5 seconds.");
            return;
        }
        this.requestPending = true;
        this.nextPlanTick = this.clientTicks + 1;
    }

    private void resetPlanStartDeferral() {
        this.groundedPlanStartTicks = 0;
        this.lastGroundedPlanStartTick = Integer.MIN_VALUE;
        this.planStartDeferTicks = 0;
    }

    private EntityPlayer findPlayerByName(String name) {
        if (this.minecraft.theWorld == null) {
            return null;
        }
        for (Object value : this.minecraft.theWorld.playerEntities) {
            EntityPlayer player = (EntityPlayer)value;
            if (!player.getName().equalsIgnoreCase(name)) continue;
            return player;
        }
        return null;
    }

    private EntityPlayer findPlayerById(UUID id) {
        if (id == null || this.minecraft.theWorld == null) {
            return null;
        }
        for (Object value : this.minecraft.theWorld.playerEntities) {
            EntityPlayer player = (EntityPlayer)value;
            if (!id.equals(player.getUniqueID())) continue;
            return player;
        }
        return null;
    }

    private boolean hasPlayer() {
        return this.minecraft.theWorld != null && this.minecraft.thePlayer != null;
    }

    private static boolean playerNearStart(Protocol.Vec start, EntityPlayerSP player) {
        double dx = start.x - player.posX;
        double dy = start.y - player.posY;
        double dz = start.z - player.posZ;
        return dx * dx + dz * dz <= 0.5625 && Math.abs(dy) <= 0.75;
    }

    private boolean playerAtGoal() {
        EntityPlayerSP player = this.minecraft.thePlayer;
        return player != null && NavigationService.occupiesGoalBlock(player.posX, player.posY, player.posZ, this.goal);
    }

    static boolean occupiesGoalBlock(double x, double y, double z, Protocol.Vec expectedGoal) {
        return expectedGoal != null && NavigationService.floor(x) == NavigationService.floor(expectedGoal.x) && NavigationService.floor(y) == NavigationService.floor(expectedGoal.y) && NavigationService.floor(z) == NavigationService.floor(expectedGoal.z);
    }

    private static long nextSafeCounter(long value) {
        return value >= 0x1FFFFFFFFFFFFFL || value < 0L ? 1L : value + 1L;
    }

    private static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static int selectPlannerPort() {
        String configured = System.getProperty("dinopath.port");
        if (configured != null) {
            try {
                int parsed = Integer.parseInt(configured);
                if (parsed > 0 && parsed <= 65535) {
                    return parsed;
                }
            }
            catch (NumberFormatException parsed) {
                // empty catch block
            }
        }
        ServerSocket reservation = null;
        try {
            reservation = new ServerSocket(0);
            reservation.setReuseAddress(false);
            int n = reservation.getLocalPort();
            return n;
        }
        catch (IOException error) {
            int n = 25570;
            return n;
        }
        finally {
            if (reservation != null) {
                try {
                    reservation.close();
                }
                catch (IOException iOException) {}
            }
        }
    }

    private static enum Mode {
        IDLE,
        GOTO,
        FOLLOW;

    }

    /** [DIAG] format a coordinate to 1 decimal for compact path logging. */
    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }
}

