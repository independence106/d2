package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

/**
 * Live-steering drop executor. Ports mineflayer's proven approach: precompute
 * NOTHING. Every tick (ground or airborne) the bot drives forward+sprint toward
 * a velocity-LEAD-adjusted aim point, real physics walks it off the edge / makes
 * it fall, and PathExecutor's AABB-contact arrival detects completion.
 *
 * This replaces the fragile schedule-based pipeline (probeDropLaunch →
 * findDropAir → replay a forward/strafe schedule), which committed to a plan
 * for ONE launch velocity and required airborne-in-1-tick. That failed when the
 * bot arrived at speed (overshoot — schedule wrong), on shallow slopes (never
 * airborne → probe null → stall), and on short falls (not enough air time to
 * steer). Live steering makes no assumptions about launch velocity or air time.
 *
 * The velocity-lead trick: when airborne and fast, aim at
 * playerPos + velocity*scale toward the exit instead of at the exit itself.
 * This compensates for momentum drift — aiming directly at the exit while
 * flying fast causes overshoot; leading the aim point corrects mid-air.
 *   scale = 2 when airborne & fast (>0.17 b/tick)
 *   scale = 1 when airborne & slow (>0.02)
 *   scale = 0 when grounded, near target (<0.3), or nearly stopped (<0.02)
 */
public class DropExecutor extends MovementExecutor {

    public DropExecutor() {}

    @Override
    public void onInit(Protocol.Move move, int index, Protocol.Path path) {
        super.onInit(move, index, path);
        stuckTickLimit = 100;
    }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        EntityPlayerSP player = minecraft.thePlayer;
        if (player == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;

        // Safety: fell way past the target (e.g. into a void / unmodeled drop).
        if (player.getEntityBoundingBox().minY < move.exit.y - 2.25) {
            lastFrame = InputFrame.IDLE;
            return TickResult.ERROR_CANCEL;
        }

        // --- Velocity-lead aim point (the one trick) ---
        double xzSpeed = Math.sqrt(player.motionX * player.motionX + player.motionZ * player.motionZ);
        double dxExit = move.exit.x - player.posX;
        double dzExit = move.exit.z - player.posZ;
        double distToExit = Math.sqrt(dxExit * dxExit + dzExit * dzExit);

        double scale = 0.0;
        if (!player.onGround) {
            if (xzSpeed > 0.17) scale = 2.0;
            else if (xzSpeed > 0.02) scale = 1.0;
        }
        if (distToExit < 0.3 || xzSpeed < 0.02) scale = 0.0;

        // Lead-adjusted aim: shift the perceived target by the bot's momentum.
        // Aim from (playerPos + velocity*scale) toward the exit.
        double leadX = player.posX + player.motionX * scale;
        double leadZ = player.posZ + player.motionZ * scale;
        float targetYaw = MovementSimulator.yawTo(leadX, leadZ, move.exit.x, move.exit.z);

        // Turn toward the lead-adjusted target, then hold forward+sprint.
        // Real physics walks the bot off the edge / falls it; steering corrects
        // drift every tick. No jump, no sneak, no precomputed plan.
        float turnedYaw = smoothTurnToward(player.rotationYaw, targetYaw, MAX_YAW_RATE);
        lastFrame = movementFrame(turnedYaw, null, true, 0.0, false, true, false);

        // Completion is detected by PathExecutor via moveReachedForPath (AABB
        // contact on the target block). monitorProgress feeds stuck detection.
        return monitorProgress(move.exit);
    }

    @Override
    protected void reset() { super.reset(); }
}
