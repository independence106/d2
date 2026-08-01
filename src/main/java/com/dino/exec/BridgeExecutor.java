package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;

public class BridgeExecutor extends MovementExecutor {

    private int bridgeStableTicks;

    public BridgeExecutor() {}
    @Override public void onInit(Protocol.Move move, int index, Protocol.Path path) { super.onInit(move, index, path); bridgeStableTicks = 0; stuckTickLimit = 75; }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;
        double feetY = player.getEntityBoundingBox().minY;
        if (Math.abs(feetY - move.entry.y) > 0.35) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (!player.onGround) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (groundedInTargetBlock(player, move.exit)) {
            if (bridgeMayComplete(player.motionX, player.motionZ, bridgeStableTicks)) { lastFrame = InputFrame.IDLE; return TickResult.COMPLETE; }
            bridgeStableTicks = (player.motionX * player.motionX + player.motionZ * player.motionZ <= 0.0025) ? bridgeStableTicks + 1 : 0;
            lastFrame = holdSneak(player.rotationYaw); return TickResult.CONTINUE;
        }
        bridgeStableTicks = 0;
        float targetYaw = yawTo(player, move.exit);
        float turnedYaw = smoothTurnToward(player.rotationYaw, targetYaw, 12f);
        float error = Math.abs(MovementSimulator.wrapDegrees(targetYaw - player.rotationYaw));
        lastFrame = error > 55f ? holdSneak(turnedYaw) : movementFrame(turnedYaw, null, true, 0.0, false, false, true);
        return TickResult.CONTINUE;
    }
    @Override protected void reset() { super.reset(); bridgeStableTicks = 0; }
    static boolean bridgeMayComplete(double mx, double mz, int st) { return st >= 2 && mx * mx + mz * mz <= 0.0025; }
}
