package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.block.Block;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.BlockPos;

public class ClimbExecutor extends MovementExecutor {

    public ClimbExecutor() {}
    @Override public void onInit(Protocol.Move move, int index, Protocol.Path path) { super.onInit(move, index, path); stuckTickLimit = 80; }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        WorldClient w = world(); EntityPlayerSP player = minecraft.thePlayer;
        if (player == null || w == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;
        if (player.isInLava()) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (!player.isOnLadder()) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        Float sy = findUniqueClimbSupportYaw(w, player);
        if (sy == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        double dy = move.exit.y - player.getEntityBoundingBox().minY;
        boolean asc = dy > 0.05;
        float pitch = smoothTurnTowardPitch(player.rotationPitch, asc ? -55f : 55f, MAX_PITCH_RATE);
        float yaw = smoothTurnToward(player.rotationYaw, sy, MAX_YAW_RATE);
        lastFrame = movementFrame(yaw, pitch, asc, 0.0, asc, false, false);
        return monitorProgress(move.exit);
    }

    private static Float findUniqueClimbSupportYaw(WorldClient w, EntityPlayerSP p) {
        int bx = floor(p.posX), by = floor(p.getEntityBoundingBox().minY), bz = floor(p.posZ);
        int[][] dirs = {{1,0},{-1,0},{0,1},{0,-1}};
        int matches = 0, cx = 0, cz = 0;
        for (int[] d : dirs) {
            boolean solid = false;
            for (int v = 0; v <= 1; v++) {
                BlockPos pos = new BlockPos(bx + d[0], by + v, bz + d[1]);
                if (!w.isBlockLoaded(pos)) return null;
                Block b = w.getBlockState(pos).getBlock();
                if (b.getMaterial().isSolid() && b.isFullCube()) solid = true;
            }
            if (!solid) continue;
            matches++; cx = d[0]; cz = d[1];
        }
        if (matches != 1) return null;
        return MovementSimulator.yawTo(p.posX, p.posZ, (double)bx + cx + 0.5, (double)bz + cz + 0.5);
    }
}
