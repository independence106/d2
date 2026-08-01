/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.block.material.Material
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.entity.Entity
 *  net.minecraft.init.Blocks
 *  net.minecraft.util.AxisAlignedBB
 *  net.minecraft.util.BlockPos
 */
package com.dino.exec;

import com.dino.exec.MovementSimulator;
import com.dino.protocol.Protocol;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;

public final class NeoPreflight {
    private static final double PLAYER_HALF_WIDTH = 0.3;
    private static final double PLAYER_HEIGHT = 1.8;
    private static final double FOOTPRINT_EPSILON = 1.0E-7;

    private NeoPreflight() {
    }

    public static Result check(WorldClient world, EntityPlayerSP player, Protocol.Move move) {
        if (world == null || player == null || move == null) {
            return Result.invalid("world, player, and move are required");
        }
        return NeoPreflight.check(new WorldBlockAccess(world, player), move.entry, move.exit, move.side);
    }

    public static Result check(BlockAccess access, Protocol.Vec entry, Protocol.Vec exit, Integer side) {
        double landingBackZ;
        double landingBackX;
        int exitZ;
        int deltaZ;
        if (access == null || entry == null || exit == null) {
            return Result.invalid("Neo geometry is incomplete");
        }
        if (side == null || side != -1 && side != 1) {
            return Result.invalid("Neo side must be -1 or 1");
        }
        if (Math.abs(entry.y - exit.y) > 1.0E-6 || Math.abs(entry.y - Math.rint(entry.y)) > 1.0E-6) {
            return Result.invalid("Neo takeoff and landing must be level integral feet positions");
        }
        int entryX = MovementSimulator.floor(entry.x);
        int entryY = MovementSimulator.floor(entry.y);
        int entryZ = MovementSimulator.floor(entry.z);
        int exitX = MovementSimulator.floor(exit.x);
        int deltaX = exitX - entryX;
        if (deltaX == 0 == ((deltaZ = (exitZ = MovementSimulator.floor(exit.z)) - entryZ) == 0)) {
            return Result.invalid("Neo movement must be cardinal");
        }
        int distance = Math.abs(deltaX) + Math.abs(deltaZ);
        if (distance != 2 && distance != 3) {
            return Result.invalid("Neo distance must be exactly 2 or 3 blocks");
        }
        int directionX = Integer.signum(deltaX);
        int directionZ = Integer.signum(deltaZ);
        int lateralX = side * directionZ;
        int lateralZ = -side.intValue() * directionX;
        String failure = NeoPreflight.requireSupport(access, entryX, entryY - 1, entryZ, "takeoff support");
        if (failure != null) {
            return Result.invalid(failure);
        }
        failure = NeoPreflight.requireClear(access, entryX, entryY + 1, entryZ, "takeoff headroom");
        if (failure != null) {
            return Result.invalid(failure);
        }
        failure = NeoPreflight.requireClear(access, entryX, entryY + 2, entryZ, "takeoff upper clearance");
        if (failure != null) {
            return Result.invalid(failure);
        }
        failure = NeoPreflight.requireSupport(access, exitX, entryY - 1, exitZ, "landing support");
        if (failure != null) {
            return Result.invalid(failure);
        }
        for (int vertical = 0; vertical <= 2; ++vertical) {
            failure = NeoPreflight.requireClear(access, exitX, entryY + vertical, exitZ, "landing clearance");
            if (failure == null) continue;
            return Result.invalid(failure);
        }
        boolean obstacleSeen = false;
        for (int step = 1; step < distance; ++step) {
            int vertical;
            boolean wallColumn;
            boolean upperWall;
            int wallX = entryX + directionX * step;
            int wallZ = entryZ + directionZ * step;
            boolean lowerWall = access.isLoaded(wallX, entryY, wallZ) && access.isFullSolid(wallX, entryY, wallZ);
            boolean bl = upperWall = access.isLoaded(wallX, entryY + 1, wallZ) && access.isFullSolid(wallX, entryY + 1, wallZ);
            if (lowerWall != upperWall) {
                return Result.invalid("two-high Neo wall is partial or obstructed");
            }
            boolean bl2 = wallColumn = lowerWall && upperWall;
            if (wallColumn) {
                obstacleSeen = true;
            } else {
                for (vertical = 0; vertical <= 2; ++vertical) {
                    failure = NeoPreflight.requireClear(access, wallX, entryY + vertical, wallZ, "Neo gap clearance");
                    if (failure == null) continue;
                    return Result.invalid(failure);
                }
            }
            for (vertical = 0; vertical <= 2; ++vertical) {
                failure = NeoPreflight.requireClear(access, wallX + lateralX, entryY + vertical, wallZ + lateralZ, "continuous Neo side corridor");
                if (failure == null) continue;
                return Result.invalid(failure);
            }
        }
        if (!obstacleSeen) {
            return Result.invalid("Neo course has no two-high obstacle");
        }
        double entryCenterX = (double)entryX + 0.5;
        double alignmentX = entryCenterX - (double)directionX * 0.8 + (double)lateralX * 0.7;
        double entryCenterZ = (double)entryZ + 0.5;
        double alignmentZ = entryCenterZ - (double)directionZ * 0.8 + (double)lateralZ * 0.7;
        failure = NeoPreflight.requireAlignmentFootprint(access, alignmentX, entryY, alignmentZ);
        if (failure != null) {
            return Result.invalid(failure);
        }
        if (directionX != 0) {
            landingBackX = (double)exitX + 0.5;
            landingBackZ = (double)exitZ + 0.5;
        } else {
            landingBackX = (double)exitX + 0.5;
            landingBackZ = (double)exitZ + 0.5;
        }
        return new Result(true, null, entryX, entryY, entryZ, exitX, exitZ, distance, directionX, directionZ, lateralX, lateralZ, alignmentX, alignmentZ, landingBackX, landingBackZ);
    }

    private static String requireFull(BlockAccess access, int x, int y, int z, String label) {
        if (!access.isLoaded(x, y, z)) {
            return label + " is in an unknown chunk";
        }
        return access.isFullSolid(x, y, z) ? null : label + " is not a full solid block";
    }

    private static String requireSupport(BlockAccess access, int x, int y, int z, String label) {
        if (!access.isLoaded(x, y, z)) {
            return label + " is in an unknown chunk";
        }
        if (access.isSlimeBlock(x, y, z)) {
            return label + " is a slime block";
        }
        return access.isFullSolid(x, y, z) ? null : label + " is not a full solid block";
    }

    private static String requireClear(BlockAccess access, int x, int y, int z, String label) {
        if (!access.isLoaded(x, y, z)) {
            return label + " is in an unknown chunk";
        }
        return access.isClear(x, y, z) ? null : label + " is obstructed or hazardous";
    }

    private static String requireAlignmentFootprint(BlockAccess access, double centerX, int feetY, double centerZ) {
        int minX = MovementSimulator.floor(centerX - 0.3 + 1.0E-7);
        int maxX = MovementSimulator.floor(centerX + 0.3 - 1.0E-7);
        int minZ = MovementSimulator.floor(centerZ - 0.3 + 1.0E-7);
        int maxZ = MovementSimulator.floor(centerZ + 0.3 - 1.0E-7);
        int maxBodyY = MovementSimulator.floor((double)feetY + 1.8 - 1.0E-7);
        boolean hasSupport = false;
        for (int x = minX; x <= maxX; ++x) {
            for (int z = minZ; z <= maxZ; ++z) {
                int supportY = feetY - 1;
                if (!access.isLoaded(x, supportY, z)) {
                    return "Neo alignment support is in an unknown chunk";
                }
                if (access.isSlimeBlock(x, supportY, z)) {
                    return "Neo alignment support is a slime block";
                }
                if (access.isFullSolid(x, supportY, z)) {
                    hasSupport = true;
                } else if (!access.isClear(x, supportY, z)) {
                    return "Neo alignment support is partial or obstructed";
                }
                for (int y = feetY; y <= maxBodyY; ++y) {
                    String failure = NeoPreflight.requireClear(access, x, y, z, "Neo alignment body clearance");
                    if (failure == null) continue;
                    return failure;
                }
            }
        }
        return hasSupport ? null : "Neo alignment footprint has no full solid support";
    }

    private static final class WorldBlockAccess
    implements BlockAccess {
        private static final double EPSILON = 1.0E-4;
        private final WorldClient world;
        private final EntityPlayerSP player;

        private WorldBlockAccess(WorldClient world, EntityPlayerSP player) {
            this.world = world;
            this.player = player;
        }

        @Override
        public boolean isLoaded(int x, int y, int z) {
            return y >= 0 && y <= 255 && this.world.isBlockLoaded(new BlockPos(x, y, z));
        }

        @Override
        public boolean isFullSolid(int x, int y, int z) {
            if (!this.isLoaded(x, y, z)) {
                return false;
            }
            Block block = this.world.getBlockState(new BlockPos(x, y, z)).getBlock();
            Material material = block.getMaterial();
            return material != null && material.isSolid() && !material.isLiquid() && block.isFullCube();
        }

        @Override
        public boolean isClear(int x, int y, int z) {
            if (!this.isLoaded(x, y, z)) {
                return false;
            }
            Block block = this.world.getBlockState(new BlockPos(x, y, z)).getBlock();
            Material material = block.getMaterial();
            if (material == null || material.isLiquid() || block == Blocks.fire || block == Blocks.web || block == Blocks.cactus || block == Blocks.portal) {
                return false;
            }
            AxisAlignedBB cell = AxisAlignedBB.fromBounds((double)((double)x + 1.0E-4), (double)((double)y + 1.0E-4), (double)((double)z + 1.0E-4), (double)((double)x + 1.0 - 1.0E-4), (double)((double)y + 1.0 - 1.0E-4), (double)((double)z + 1.0 - 1.0E-4));
            List collisions = this.world.getCollidingBoundingBoxes((Entity)this.player, cell);
            return collisions != null && collisions.isEmpty();
        }

        @Override
        public boolean isSlimeBlock(int x, int y, int z) {
            return this.isLoaded(x, y, z) && this.world.getBlockState(new BlockPos(x, y, z)).getBlock() == Blocks.slime_block;
        }
    }

    public static final class Result {
        public final boolean valid;
        public final String reason;
        public final int entryX;
        public final int entryY;
        public final int entryZ;
        public final int exitX;
        public final int exitZ;
        public final int distance;
        public final int directionX;
        public final int directionZ;
        public final int lateralX;
        public final int lateralZ;
        public final double alignmentX;
        public final double alignmentZ;
        public final double landingBackX;
        public final double landingBackZ;

        private Result(boolean valid, String reason, int entryX, int entryY, int entryZ, int exitX, int exitZ, int distance, int directionX, int directionZ, int lateralX, int lateralZ, double alignmentX, double alignmentZ, double landingBackX, double landingBackZ) {
            this.valid = valid;
            this.reason = reason;
            this.entryX = entryX;
            this.entryY = entryY;
            this.entryZ = entryZ;
            this.exitX = exitX;
            this.exitZ = exitZ;
            this.distance = distance;
            this.directionX = directionX;
            this.directionZ = directionZ;
            this.lateralX = lateralX;
            this.lateralZ = lateralZ;
            this.alignmentX = alignmentX;
            this.alignmentZ = alignmentZ;
            this.landingBackX = landingBackX;
            this.landingBackZ = landingBackZ;
        }

        static Result invalid(String reason) {
            return new Result(false, reason, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0.0, 0.0, 0.0, 0.0);
        }
    }

    public static interface BlockAccess {
        public boolean isLoaded(int var1, int var2, int var3);

        public boolean isFullSolid(int var1, int var2, int var3);

        public boolean isClear(int var1, int var2, int var3);

        default public boolean isSlimeBlock(int x, int y, int z) {
            return false;
        }
    }
}

