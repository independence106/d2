/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.util.BlockPos
 */
package com.dino.interaction;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.util.BlockPos;

public final class ServerBlockAckTracker {
    public static final ServerBlockAckTracker GLOBAL = new ServerBlockAckTracker(256);
    private final int capacity;
    private final LinkedHashMap<BlockPos, Ack> latest = new LinkedHashMap();
    private final LinkedHashMap<BlockPos, Integer> pendingExpected = new LinkedHashMap();
    private long sequence;
    private long generation = 1L;

    public ServerBlockAckTracker(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    public synchronized long watermark() {
        return this.sequence;
    }

    public synchronized long generation() {
        return this.generation;
    }

    public synchronized void reset() {
        this.latest.clear();
        this.pendingExpected.clear();
        this.sequence = 0L;
        this.generation = this.generation == Long.MAX_VALUE ? 1L : this.generation + 1L;
    }

    public synchronized void beginMutation(BlockPos position, int expectedStateId) {
        if (position == null || expectedStateId < 0 || expectedStateId > 65535) {
            return;
        }
        BlockPos immutable = ServerBlockAckTracker.copy(position);
        this.pendingExpected.remove(immutable);
        this.pendingExpected.put(immutable, expectedStateId);
        while (this.pendingExpected.size() > this.capacity) {
            Iterator<Map.Entry<BlockPos, Integer>> iterator = this.pendingExpected.entrySet().iterator();
            iterator.next();
            iterator.remove();
        }
    }

    public synchronized void cancelUnstartedMutation(BlockPos position) {
        this.pendingExpected.remove(position);
    }

    public synchronized List<SnapshotOverride> snapshotOverridesForChunk(int chunkX, int chunkZ) {
        ArrayList<SnapshotOverride> result = new ArrayList<SnapshotOverride>();
        for (Map.Entry<BlockPos, Integer> entry : this.pendingExpected.entrySet()) {
            BlockPos position = entry.getKey();
            if (position.getX() >> 4 != chunkX || position.getZ() >> 4 != chunkZ) continue;
            result.add(new SnapshotOverride(position, entry.getValue()));
        }
        return result;
    }

    public synchronized List<SnapshotOverride> pendingOverridesForChunkData(int chunkX, int chunkZ, int sectionMask, boolean fullChunk) {
        ArrayList<SnapshotOverride> result = new ArrayList<SnapshotOverride>();
        for (Map.Entry<BlockPos, Integer> entry : this.pendingExpected.entrySet()) {
            BlockPos position = entry.getKey();
            if (!ServerBlockAckTracker.coveredByChunkData(position, chunkX, chunkZ, sectionMask, fullChunk)) continue;
            result.add(new SnapshotOverride(position, entry.getValue()));
        }
        return result;
    }

    public synchronized void discardPendingForChunkData(int chunkX, int chunkZ, int sectionMask, boolean fullChunk) {
        Iterator<Map.Entry<BlockPos, Integer>> iterator = this.pendingExpected.entrySet().iterator();
        while (iterator.hasNext()) {
            BlockPos position = iterator.next().getKey();
            if (!ServerBlockAckTracker.coveredByChunkData(position, chunkX, chunkZ, sectionMask, fullChunk)) continue;
            iterator.remove();
        }
    }

    private static boolean coveredByChunkData(BlockPos position, int chunkX, int chunkZ, int sectionMask, boolean fullChunk) {
        if (position.getX() >> 4 != chunkX || position.getZ() >> 4 != chunkZ) {
            return false;
        }
        int section = position.getY() >> 4;
        return fullChunk || section >= 0 && section < 16 && (sectionMask & 1 << section) != 0;
    }

    public synchronized void record(BlockPos position, int stateId) {
        if (position == null || stateId < 0 || stateId > 65535) {
            return;
        }
        if (this.sequence == Long.MAX_VALUE) {
            this.reset();
        }
        ++this.sequence;
        BlockPos immutable = ServerBlockAckTracker.copy(position);
        this.pendingExpected.remove(immutable);
        this.latest.remove(immutable);
        this.latest.put(immutable, new Ack(this.sequence, stateId));
        while (this.latest.size() > this.capacity) {
            Iterator<Map.Entry<BlockPos, Ack>> iterator = this.latest.entrySet().iterator();
            iterator.next();
            iterator.remove();
        }
    }

    public synchronized Integer latestStateAfter(BlockPos position, long watermark) {
        Ack ack = this.latest.get(position);
        if (ack == null || ack.sequence <= watermark) {
            return null;
        }
        return ack.stateId;
    }

    public synchronized Integer latestKnownState(BlockPos position) {
        Ack ack = this.latest.get(position);
        return ack == null ? null : Integer.valueOf(ack.stateId);
    }

    private static BlockPos copy(BlockPos position) {
        return new BlockPos(position.getX(), position.getY(), position.getZ());
    }

    private static final class Ack {
        final long sequence;
        final int stateId;

        Ack(long sequence, int stateId) {
            this.sequence = sequence;
            this.stateId = stateId;
        }
    }

    public static final class SnapshotOverride {
        public final BlockPos position;
        public final int expectedStateId;

        SnapshotOverride(BlockPos position, int expectedStateId) {
            this.position = position;
            this.expectedStateId = expectedStateId;
        }
    }
}

