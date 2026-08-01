/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.block.state.IBlockState
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.init.Blocks
 *  net.minecraft.util.AxisAlignedBB
 *  net.minecraft.util.BlockPos
 *  net.minecraft.world.World
 */
package com.dino;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.world.World;

final class GoalResolver {
    private static final double EPSILON = 1.0E-7;
    private static final double FOOTPRINT_MIN = 0.2;
    private static final double FOOTPRINT_MAX = 0.8;
    private static final double MIN_SUPPORT_OVERLAP = 0.3;
    private static final double PLAYER_HEIGHT = 1.8;

    private GoalResolver() {
    }

    static int resolveY(WorldClient world, int x, int requestedY, int z) {
        if (requestedY < 0 || requestedY > 255) {
            throw new IllegalArgumentException("requested Y is outside planner bounds");
        }
        if (world == null || requestedY == 255) {
            return requestedY;
        }
        BlockPos position = new BlockPos(x, requestedY, z);
        if (!world.isBlockLoaded(position)) {
            return requestedY;
        }
        IBlockState state = world.getBlockState(position);
        ArrayList<AxisAlignedBB> collisionBoxes = new ArrayList<AxisAlignedBB>();
        AxisAlignedBB query = new AxisAlignedBB((double)x, (double)requestedY, (double)z, (double)x + 1.0, (double)requestedY + 2.0, (double)z + 1.0);
        state.getBlock().addCollisionBoxesToList((World)world, position, state, query, collisionBoxes, null);
        ArrayList<Box> localBoxes = new ArrayList<Box>(collisionBoxes.size());
        for (AxisAlignedBB box : collisionBoxes) {
            localBoxes.add(new Box(box.minX - (double)x, box.minY - (double)requestedY, box.minZ - (double)z, box.maxX - (double)x, box.maxY - (double)requestedY, box.maxZ - (double)z));
        }
        int geometryResolved = GoalResolver.resolveY(requestedY, 0, 255, localBoxes);
        if (geometryResolved != requestedY) {
            return geometryResolved;
        }
        boolean requestedStandable = GoalResolver.hasClearStandableSurface(world, x, requestedY, z);
        boolean lowerStandable = requestedY > 0 && GoalResolver.hasClearStandableSurface(world, x, requestedY - 1, z);
        return GoalResolver.selectResolvedY(requestedY, geometryResolved, requestedStandable, lowerStandable);
    }

    static int resolveY(int requestedY, int minimumY, int maximumY, List<Box> boxes) {
        if (minimumY > maximumY || requestedY < minimumY || requestedY > maximumY) {
            throw new IllegalArgumentException("requested Y is outside planner bounds");
        }
        if (requestedY == maximumY) {
            return requestedY;
        }
        List<Box> candidates = boxes == null ? Collections.<Box>emptyList() : boxes;
        for (Box box : candidates) {
            if (box == null || !GoalResolver.exposesCenteredTop(box)) continue;
            return requestedY + 1;
        }
        return requestedY;
    }

    static int selectResolvedY(int requestedY, int geometryResolved, boolean requestedStandable, boolean lowerStandable) {
        if (geometryResolved != requestedY || requestedY <= 0 || requestedStandable || !lowerStandable) {
            return geometryResolved;
        }
        return requestedY - 1;
    }

    private static boolean hasClearStandableSurface(WorldClient world, int x, int feetBucketY, int z) {
        AxisAlignedBB query = new AxisAlignedBB((double)x, (double)feetBucketY - 1.0, (double)z, (double)x + 1.0, (double)feetBucketY + 2.8, (double)z + 1.0);
        for (int blockY = feetBucketY - 1; blockY <= feetBucketY; ++blockY) {
            if (blockY < 0 || blockY > 255) continue;
            BlockPos supportPos = new BlockPos(x, blockY, z);
            if (!world.isBlockLoaded(supportPos)) {
                return false;
            }
            IBlockState supportState = world.getBlockState(supportPos);
            if (GoalResolver.isForbidden(supportState)) continue;
            ArrayList<AxisAlignedBB> boxes = new ArrayList<AxisAlignedBB>();
            supportState.getBlock().addCollisionBoxesToList((World)world, supportPos, supportState, query, boxes, null);
            for (AxisAlignedBB box : boxes) {
                double localTop = box.maxY - (double)blockY;
                double overlapX = Math.min((double)x + 0.8, box.maxX) - Math.max((double)x + 0.2, box.minX);
                double overlapZ = Math.min((double)z + 0.8, box.maxZ) - Math.max((double)z + 0.2, box.minZ);
                if (localTop > 1.0000001 || box.maxY - box.minY <= 1.0E-7 || overlapX < 0.2999999 || overlapZ < 0.2999999 || box.maxY < (double)feetBucketY - 1.0E-7 || box.maxY > (double)feetBucketY + 0.999999 + 1.0E-7 || !GoalResolver.isPlayerAreaClear(world, x, box.maxY, z)) continue;
                return true;
            }
        }
        return false;
    }

    private static boolean isPlayerAreaClear(WorldClient world, int x, double feetY, int z) {
        AxisAlignedBB playerBox = new AxisAlignedBB((double)x + 0.2, feetY, (double)z + 0.2, (double)x + 0.8, feetY + 1.8, (double)z + 0.8);
        if (GoalResolver.hasBlockCollision(world, playerBox)) {
            return false;
        }
        int fromY = Math.max(0, GoalResolver.floor(feetY));
        int toY = Math.min(255, GoalResolver.floor(feetY + 1.8 - 1.0E-7));
        for (int y = fromY; y <= toY; ++y) {
            BlockPos position = new BlockPos(x, y, z);
            if (world.isBlockLoaded(position) && !GoalResolver.isForbidden(world.getBlockState(position))) continue;
            return false;
        }
        return true;
    }

    private static boolean hasBlockCollision(WorldClient world, AxisAlignedBB box) {
        int minX = GoalResolver.floor(box.minX + 1.0E-7);
        int maxX = GoalResolver.floor(box.maxX - 1.0E-7);
        int minY = Math.max(0, GoalResolver.floor(box.minY + 1.0E-7));
        int maxY = Math.min(255, GoalResolver.floor(box.maxY - 1.0E-7));
        int minZ = GoalResolver.floor(box.minZ + 1.0E-7);
        int maxZ = GoalResolver.floor(box.maxZ - 1.0E-7);
        ArrayList collisions = new ArrayList();
        for (int y = minY; y <= maxY; ++y) {
            for (int z = minZ; z <= maxZ; ++z) {
                for (int x = minX; x <= maxX; ++x) {
                    BlockPos position = new BlockPos(x, y, z);
                    if (!world.isBlockLoaded(position)) {
                        return true;
                    }
                    IBlockState state = world.getBlockState(position);
                    state.getBlock().addCollisionBoxesToList((World)world, position, state, box, collisions, null);
                    if (collisions.isEmpty()) continue;
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isForbidden(IBlockState state) {
        if (state == null) {
            return true;
        }
        Block block = state.getBlock();
        return block == Blocks.flowing_water || block == Blocks.water || block == Blocks.flowing_lava || block == Blocks.lava || block == Blocks.ladder || block == Blocks.vine || block == Blocks.fire || block == Blocks.web || block == Blocks.cactus || block == Blocks.portal || block == Blocks.end_portal || block == Blocks.slime_block;
    }

    private static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }

    private static boolean exposesCenteredTop(Box box) {
        double overlapX = Math.min(0.8, box.maxX) - Math.max(0.2, box.minX);
        double overlapZ = Math.min(0.8, box.maxZ) - Math.max(0.2, box.minZ);
        return Math.abs(box.maxY - 1.0) <= 1.0E-7 && box.maxY - box.minY > 1.0E-7 && overlapX >= 0.2999999 && overlapZ >= 0.2999999;
    }

    private static final class ProtocolBounds {
        static final int MIN_Y = 0;
        static final int MAX_Y = 255;

        private ProtocolBounds() {
        }
    }

    static final class Box {
        final double minX;
        final double minY;
        final double minZ;
        final double maxX;
        final double maxY;
        final double maxZ;

        Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }
    }
}

