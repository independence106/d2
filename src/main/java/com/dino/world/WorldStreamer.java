/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonArray
 *  com.google.gson.JsonElement
 *  com.google.gson.JsonPrimitive
 *  net.minecraft.block.state.IBlockState
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.util.BlockPos
 *  net.minecraft.world.chunk.Chunk
 *  net.minecraft.world.chunk.storage.ExtendedBlockStorage
 */
package com.dino.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.dino.PlannerStateIds;
import com.dino.bridge.PlannerBridge;
import com.dino.interaction.ServerBlockAckTracker;
import com.dino.protocol.Protocol;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.BlockPos;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class WorldStreamer {
    private static final int CHUNKS_PER_TICK = 1;
    private static final int BLOCK_DELTAS_PER_TICK = 64;
    private final PlannerBridge bridge;
    private final LinkedHashSet<Long> pendingChunks = new LinkedHashSet();
    private final LinkedHashSet<Long> authoritativeChunks = new LinkedHashSet();
    private final Set<Long> mirroredChunks = new HashSet<Long>();
    private final Set<Long> preparedGoalChunks = new HashSet<Long>();
    private final LinkedHashMap<BlockPos, Integer> deferredBlockUpdates = new LinkedHashMap();
    private WorldClient world;
    private int dimension = Integer.MIN_VALUE;
    private long epoch;
    private long revision;
    private boolean plannerReady;
    private int scanTicks;
    private int lastCenterX = Integer.MIN_VALUE;
    private int lastCenterZ = Integer.MIN_VALUE;

    public WorldStreamer(PlannerBridge bridge) {
        this.bridge = bridge;
    }

    public void tick(Minecraft minecraft, boolean pauseSnapshotWrites) {
        WorldClient current = minecraft.theWorld;
        if (current == null) {
            if (this.world != null) {
                this.leaveWorld();
            }
            return;
        }
        int currentDimension = current.provider.getDimensionId();
        if (current != this.world || currentDimension != this.dimension) {
            this.enterWorld(current, currentDimension);
        }
        if (!this.plannerReady) {
            return;
        }
        if (++this.scanTicks >= 20 || this.lastCenterX == Integer.MIN_VALUE) {
            this.scanTicks = 0;
            this.queueVisibleChunks(minecraft);
        }
        if (!pauseSnapshotWrites && this.flushDeferredBlockUpdates()) {
            return;
        }
        SnapshotWriteDisposition nextWrite = WorldStreamer.snapshotWriteDisposition(!this.authoritativeChunks.isEmpty(), !this.pendingChunks.isEmpty(), pauseSnapshotWrites);
        if (nextWrite == SnapshotWriteDisposition.AUTHORITATIVE) {
            this.sendNextAuthoritativeChunk();
            return;
        }
        if (nextWrite == SnapshotWriteDisposition.NONE) {
            return;
        }
        for (int i = 0; i < 1 && this.sendNextChunk(); ++i) {
        }
    }

    public void plannerReady() {
        this.plannerReady = true;
        if (this.world != null) {
            this.beginSnapshot();
        }
    }

    public void plannerDisconnected() {
        this.plannerReady = false;
        this.pendingChunks.clear();
        this.authoritativeChunks.clear();
        this.mirroredChunks.clear();
        this.preparedGoalChunks.clear();
        this.deferredBlockUpdates.clear();
    }

    public void onChunkLoad(WorldClient eventWorld, Chunk chunk) {
        if (eventWorld == this.world) {
            this.pendingChunks.add(WorldStreamer.key(chunk.xPosition, chunk.zPosition));
        }
    }

    public void onChunkDataApplied(WorldClient eventWorld, int cx, int cz, int sectionMask, boolean fullChunk) {
        boolean sameWorld = eventWorld == this.world;
        long chunkKey = WorldStreamer.key(cx, cz);
        boolean loaded = sameWorld && this.world.getChunkProvider().chunkExists(cx, cz);
        ChunkDataDisposition disposition = WorldStreamer.chunkDataDisposition(sameWorld, loaded, this.mirroredChunks.contains(chunkKey));
        if (loaded) {
            WorldStreamer.reconcileChunkDataAcknowledgements(eventWorld, cx, cz, sectionMask, fullChunk);
        }
        if (disposition == ChunkDataDisposition.IGNORE) {
            if (sameWorld) {
                this.pendingChunks.remove(chunkKey);
                this.authoritativeChunks.remove(chunkKey);
            }
            return;
        }
        if (disposition == ChunkDataDisposition.AUTHORITATIVE) {
            this.pendingChunks.remove(chunkKey);
            this.authoritativeChunks.add(chunkKey);
        } else {
            this.pendingChunks.add(chunkKey);
        }
    }

    private static void reconcileChunkDataAcknowledgements(WorldClient eventWorld, int chunkX, int chunkZ, int sectionMask, boolean fullChunk) {
        ServerBlockAckTracker tracker = ServerBlockAckTracker.GLOBAL;
        List<ServerBlockAckTracker.SnapshotOverride> affected = tracker.pendingOverridesForChunkData(chunkX, chunkZ, sectionMask, fullChunk);
        for (ServerBlockAckTracker.SnapshotOverride override : affected) {
            int stateId = PlannerStateIds.encode(eventWorld.getBlockState(override.position));
            if (stateId >= 0) {
                tracker.record(override.position, stateId);
                continue;
            }
            tracker.cancelUnstartedMutation(override.position);
        }
        tracker.discardPendingForChunkData(chunkX, chunkZ, sectionMask, fullChunk);
    }

    static ChunkDataDisposition chunkDataDisposition(boolean sameWorld, boolean loaded, boolean mirrored) {
        if (!sameWorld || !loaded) {
            return ChunkDataDisposition.IGNORE;
        }
        return mirrored ? ChunkDataDisposition.AUTHORITATIVE : ChunkDataDisposition.BACKGROUND;
    }

    static SnapshotWriteDisposition snapshotWriteDisposition(boolean authoritativePending, boolean backgroundPending, boolean pauseBackgroundWrites) {
        if (authoritativePending) {
            return SnapshotWriteDisposition.AUTHORITATIVE;
        }
        if (backgroundPending && !pauseBackgroundWrites) {
            return SnapshotWriteDisposition.BACKGROUND;
        }
        return SnapshotWriteDisposition.NONE;
    }

    public void onChunkUnload(WorldClient eventWorld, Chunk chunk) {
        long next;
        if (eventWorld != this.world) {
            return;
        }
        WorldStreamer.invalidateAcknowledgementsForChunkUnload(ServerBlockAckTracker.GLOBAL);
        long key = WorldStreamer.key(chunk.xPosition, chunk.zPosition);
        this.pendingChunks.remove(key);
        this.authoritativeChunks.remove(key);
        this.preparedGoalChunks.remove(key);
        if (this.mirroredChunks.remove(key) && this.plannerReady && !this.bridge.send(Protocol.chunkUnload(this.epoch, next = this.nextRevision(), chunk.xPosition, chunk.zPosition))) {
            this.plannerDisconnected();
        }
    }

    static void invalidateAcknowledgementsForChunkUnload(ServerBlockAckTracker tracker) {
        tracker.reset();
    }

    public void onBlockChanged(WorldClient eventWorld, BlockPos position, IBlockState state, boolean defer) {
        if (eventWorld != this.world || position.getY() < 0 || position.getY() > 255) {
            return;
        }
        long chunkKey = WorldStreamer.key(position.getX() >> 4, position.getZ() >> 4);
        if (!this.plannerReady || !this.mirroredChunks.contains(chunkKey)) {
            this.pendingChunks.add(chunkKey);
            return;
        }
        int stateId = PlannerStateIds.encode(state);
        if (defer) {
            WorldStreamer.coalesceBlockUpdate(this.deferredBlockUpdates, position, stateId);
            return;
        }
        this.sendBlockUpdate(position, stateId, chunkKey);
    }

    private void sendBlockUpdate(BlockPos position, int stateId, long chunkKey) {
        if (stateId < 0) {
            this.authoritativeChunks.add(chunkKey);
            return;
        }
        long next = this.nextRevision();
        if (!this.bridge.send(Protocol.blockDelta(this.epoch, next, position.getX(), position.getY(), position.getZ(), stateId))) {
            this.plannerDisconnected();
            this.pendingChunks.add(chunkKey);
        }
    }

    static void coalesceBlockUpdate(Map<BlockPos, Integer> updates, BlockPos position, int stateId) {
        BlockPos immutable = new BlockPos(position.getX(), position.getY(), position.getZ());
        updates.put(immutable, stateId);
    }

    private boolean flushDeferredBlockUpdates() {
        if (this.deferredBlockUpdates.isEmpty()) {
            return false;
        }
        Iterator<Map.Entry<BlockPos, Integer>> iterator = this.deferredBlockUpdates.entrySet().iterator();
        for (int sent = 0; iterator.hasNext() && sent < 64; ++sent) {
            Map.Entry<BlockPos, Integer> update = iterator.next();
            iterator.remove();
            BlockPos position = update.getKey();
            long chunkKey = WorldStreamer.key(position.getX() >> 4, position.getZ() >> 4);
            if (!this.mirroredChunks.contains(chunkKey)) {
                this.pendingChunks.add(chunkKey);
                continue;
            }
            this.sendBlockUpdate(position, update.getValue(), chunkKey);
            if (this.plannerReady) continue;
            return true;
        }
        return true;
    }

    public void prepareGoal(Protocol.Vec goal) {
        Minecraft minecraft = Minecraft.getMinecraft();
        this.preparedGoalChunks.clear();
        if (this.world == null || minecraft.thePlayer == null || goal == null) {
            return;
        }
        int startX = WorldStreamer.floor(minecraft.thePlayer.posX) >> 4;
        int startZ = WorldStreamer.floor(minecraft.thePlayer.posZ) >> 4;
        int goalX = WorldStreamer.floor(goal.x) >> 4;
        int goalZ = WorldStreamer.floor(goal.z) >> 4;
        int distance = Math.max(Math.abs(goalX - startX), Math.abs(goalZ - startZ));
        int samples = Math.min(128, Math.max(1, distance));
        ArrayList<Long> corridor = new ArrayList<Long>();
        for (int i = 0; i <= samples; ++i) {
            double progress = (double)i / (double)samples;
            int cx = (int)Math.round((double)startX + (double)(goalX - startX) * progress);
            int cz = (int)Math.round((double)startZ + (double)(goalZ - startZ) * progress);
            for (int dx = -1; dx <= 1; ++dx) {
                for (int dz = -1; dz <= 1; ++dz) {
                    this.addRequiredIfLoaded(corridor, cx + dx, cz + dz);
                }
            }
        }
        LinkedHashSet<Long> prioritized = new LinkedHashSet<Long>(corridor);
        prioritized.addAll(this.pendingChunks);
        this.pendingChunks.clear();
        this.pendingChunks.addAll(prioritized);
    }

    public void refreshGoal(Protocol.Vec goal) {
        this.prepareGoal(goal);
        if (this.world == null || goal == null) {
            return;
        }
        int cx = WorldStreamer.floor(goal.x) >> 4;
        int cz = WorldStreamer.floor(goal.z) >> 4;
        if (!this.world.getChunkProvider().chunkExists(cx, cz)) {
            return;
        }
        long chunk = WorldStreamer.key(cx, cz);
        if (this.mirroredChunks.contains(chunk)) {
            this.pendingChunks.remove(chunk);
            this.authoritativeChunks.add(chunk);
        }
    }

    public WorldClient world() {
        return this.world;
    }

    public long epoch() {
        return this.epoch;
    }

    public long revision() {
        return this.revision;
    }

    public boolean isPlannerReady() {
        return this.plannerReady;
    }

    public boolean hasPlanningSeed() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (!this.plannerReady || this.world == null || minecraft.thePlayer == null) {
            return false;
        }
        return this.mirroredChunks.contains(WorldStreamer.key(WorldStreamer.floor(minecraft.thePlayer.posX) >> 4, WorldStreamer.floor(minecraft.thePlayer.posZ) >> 4));
    }

    public boolean hasAuthoritativePending() {
        return !this.authoritativeChunks.isEmpty();
    }

    public boolean hasDeferredBlockUpdates() {
        return !this.deferredBlockUpdates.isEmpty();
    }

    public boolean hasPreparedGoalPending() {
        return WorldStreamer.hasUnmirrored(this.preparedGoalChunks, this.mirroredChunks);
    }

    static boolean hasUnmirrored(Set<Long> required, Set<Long> mirrored) {
        for (Long chunk : required) {
            if (mirrored.contains(chunk)) continue;
            return true;
        }
        return false;
    }

    public boolean isStreaming() {
        return !this.pendingChunks.isEmpty() || !this.authoritativeChunks.isEmpty() || !this.deferredBlockUpdates.isEmpty();
    }

    private void enterWorld(WorldClient nextWorld, int nextDimension) {
        ServerBlockAckTracker.GLOBAL.reset();
        this.world = nextWorld;
        this.dimension = nextDimension;
        this.epoch = this.epoch == 0x1FFFFFFFFFFFFFL ? 1L : this.epoch + 1L;
        this.revision = 0L;
        this.pendingChunks.clear();
        this.authoritativeChunks.clear();
        this.mirroredChunks.clear();
        this.preparedGoalChunks.clear();
        this.deferredBlockUpdates.clear();
        this.lastCenterX = Integer.MIN_VALUE;
        this.lastCenterZ = Integer.MIN_VALUE;
        if (this.plannerReady) {
            this.beginSnapshot();
        }
    }

    private void leaveWorld() {
        ServerBlockAckTracker.GLOBAL.reset();
        this.world = null;
        this.dimension = Integer.MIN_VALUE;
        this.pendingChunks.clear();
        this.authoritativeChunks.clear();
        this.mirroredChunks.clear();
        this.preparedGoalChunks.clear();
        this.deferredBlockUpdates.clear();
        this.lastCenterX = Integer.MIN_VALUE;
        this.lastCenterZ = Integer.MIN_VALUE;
        this.revision = 0L;
    }

    private void beginSnapshot() {
        this.revision = 0L;
        this.pendingChunks.clear();
        this.authoritativeChunks.clear();
        this.mirroredChunks.clear();
        this.preparedGoalChunks.clear();
        this.deferredBlockUpdates.clear();
        if (!this.bridge.send(Protocol.worldReset(this.epoch, this.dimension))) {
            this.plannerDisconnected();
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        this.queueVisibleChunks(minecraft);
    }

    private void queueVisibleChunks(Minecraft minecraft) {
        if (this.world == null || minecraft.thePlayer == null) {
            return;
        }
        int centerX = WorldStreamer.floor(minecraft.thePlayer.posX) >> 4;
        int centerZ = WorldStreamer.floor(minecraft.thePlayer.posZ) >> 4;
        int radius = Math.max(2, Math.min(4, minecraft.gameSettings.renderDistanceChunks));
        if (centerX == this.lastCenterX && centerZ == this.lastCenterZ && !this.pendingChunks.isEmpty()) {
            return;
        }
        this.lastCenterX = centerX;
        this.lastCenterZ = centerZ;
        ArrayList<Long> visible = new ArrayList<Long>();
        for (int ring = 0; ring <= radius; ++ring) {
            for (int dx = -ring; dx <= ring; ++dx) {
                this.addIfLoaded(visible, centerX + dx, centerZ - ring);
                if (ring == 0) continue;
                this.addIfLoaded(visible, centerX + dx, centerZ + ring);
            }
            for (int dz = -ring + 1; dz <= ring - 1; ++dz) {
                this.addIfLoaded(visible, centerX - ring, centerZ + dz);
                if (ring == 0) continue;
                this.addIfLoaded(visible, centerX + ring, centerZ + dz);
            }
        }
        this.pendingChunks.addAll(visible);
    }

    private void addIfLoaded(List<Long> result, int cx, int cz) {
        long key;
        if (this.world.getChunkProvider().chunkExists(cx, cz) && !this.mirroredChunks.contains(key = WorldStreamer.key(cx, cz))) {
            result.add(key);
        }
    }

    private void addRequiredIfLoaded(List<Long> result, int cx, int cz) {
        if (!this.world.getChunkProvider().chunkExists(cx, cz)) {
            return;
        }
        long chunk = WorldStreamer.key(cx, cz);
        this.preparedGoalChunks.add(chunk);
        if (!this.mirroredChunks.contains(chunk)) {
            result.add(chunk);
        }
    }

    private boolean sendNextAuthoritativeChunk() {
        return this.sendNextChunk(this.authoritativeChunks);
    }

    private boolean sendNextChunk() {
        return this.sendNextChunk(this.pendingChunks);
    }

    private boolean sendNextChunk(LinkedHashSet<Long> queue) {
        if (queue.isEmpty() || this.world == null) {
            return false;
        }
        Iterator iterator = queue.iterator();
        long encoded = (Long)iterator.next();
        iterator.remove();
        int cx = (int)(encoded >> 32);
        int cz = (int)encoded;
        if (!this.world.getChunkProvider().chunkExists(cx, cz)) {
            return true;
        }
        Chunk chunk = this.world.getChunkFromChunkCoords(cx, cz);
        JsonArray blocks = this.encodeChunk(chunk);
        long next = this.nextRevision();
        if (!this.bridge.send(Protocol.chunkReplace(this.epoch, next, cx, cz, blocks))) {
            --this.revision;
            queue.add(encoded);
            this.plannerDisconnected();
            return false;
        }
        this.mirroredChunks.add(encoded);
        return true;
    }

    private JsonArray encodeChunk(Chunk chunk) {
        JsonArray blocks = new JsonArray();
        HashMap<Integer, Integer> overrides = new HashMap<Integer, Integer>();
        for (ServerBlockAckTracker.SnapshotOverride override : ServerBlockAckTracker.GLOBAL.snapshotOverridesForChunk(chunk.xPosition, chunk.zPosition)) {
            int y = override.position.getY();
            if (y < 0 || y >= 256) continue;
            int packed = y << 8 | (override.position.getZ() & 0xF) << 4 | override.position.getX() & 0xF;
            overrides.put(packed, override.expectedStateId);
        }
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int sectionIndex = 0; sectionIndex < sections.length; ++sectionIndex) {
            ExtendedBlockStorage section = sections[sectionIndex];
            if ((section == null || section.isEmpty()) && overrides.isEmpty()) continue;
            char[] data = section == null ? null : section.getData();
            int baseY = sectionIndex << 4;
            for (int localY = 0; localY < 16; ++localY) {
                for (int localZ = 0; localZ < 16; ++localZ) {
                    for (int localX = 0; localX < 16; ++localX) {
                        int packed;
                        int index = localY << 8 | localZ << 4 | localX;
                        char liveStateId = data == null ? (char)'\u0000' : data[index];
                        int stateId = WorldStreamer.effectiveSnapshotState(liveStateId, (Integer)overrides.get(packed = baseY + localY << 8 | localZ << 4 | localX));
                        if (stateId == 0) continue;
                        JsonArray tuple = new JsonArray();
                        tuple.add((JsonElement)new JsonPrimitive((Number)((chunk.xPosition << 4) + localX)));
                        tuple.add((JsonElement)new JsonPrimitive((Number)(baseY + localY)));
                        tuple.add((JsonElement)new JsonPrimitive((Number)((chunk.zPosition << 4) + localZ)));
                        tuple.add((JsonElement)new JsonPrimitive((Number)stateId));
                        blocks.add((JsonElement)tuple);
                    }
                }
            }
        }
        return blocks;
    }

    static int effectiveSnapshotState(int liveStateId, Integer pendingExpectedStateId) {
        return pendingExpectedStateId == null ? liveStateId : pendingExpectedStateId;
    }

    private long nextRevision() {
        if (this.revision == 0x1FFFFFFFFFFFFFL) {
            this.enterWorld(this.world, this.dimension);
        }
        return ++this.revision;
    }

    private static long key(int cx, int cz) {
        return (long)cx << 32 | (long)cz & 0xFFFFFFFFL;
    }

    private static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }

    static enum SnapshotWriteDisposition {
        NONE,
        BACKGROUND,
        AUTHORITATIVE;

    }

    static enum ChunkDataDisposition {
        IGNORE,
        BACKGROUND,
        AUTHORITATIVE;

    }
}

