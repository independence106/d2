package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;

public class StraightDownExecutor extends MovementExecutor {
    public StraightDownExecutor() {}
    @Override public void onInit(Protocol.Move move, int index, Protocol.Path path) { super.onInit(move, index, path); stuckTickLimit = 40; }
    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;
        if (player.isInLava() || player.isInWater()) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (player.isOnLadder()) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (player.getEntityBoundingBox().minY < move.exit.y - 2.25) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (player.onGround && movementTicks >= 3) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        lastFrame = InputFrame.IDLE;
        return TickResult.CONTINUE;
    }
}
