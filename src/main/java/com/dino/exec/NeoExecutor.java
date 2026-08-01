package com.dino.exec;

import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

public class NeoExecutor extends MovementExecutor {

    private NeoPreflight.Result neoGeometry;
    private NeoPhaseController neoPhases;
    private MovementSimulator.NeoPlan neoPlan;
    private int neoPlanTicks;
    private int neoStableTicks;
    private boolean neoLaunched;
    private boolean neoWasAirborne;
    private boolean neoScheduleArmed;
    private boolean neoTurnStarted;
    private boolean neoStrafeStarted;

    public NeoExecutor() {}
    @Override public void onInit(Protocol.Move move, int index, Protocol.Path path) {
        super.onInit(move, index, path);
        neoGeometry = null; neoPhases = null; neoPlan = null; neoPlanTicks = 0; neoStableTicks = 0;
        neoLaunched = false; neoWasAirborne = false; neoScheduleArmed = false;
        neoTurnStarted = false; neoStrafeStarted = false; stuckTickLimit = 145;
    }

    @Override
    public TickResult onTick(Protocol.Move move, int tick, int index, Protocol.Path path) {
        WorldClient w = world(); EntityPlayerSP player = minecraft.thePlayer;
        if (player == null || w == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_ABORT; }
        movementTicks++;
        if (neoGeometry == null) {
            String unsupported = simulator.unsupportedPhysicsReason(player);
            if (unsupported != null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            neoGeometry = NeoPreflight.check(w, player, move);
            if (!neoGeometry.valid) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            neoPhases = new NeoPhaseController();
        }
        if (!neoPhases.tickWithinBounds()) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        switch (neoPhases.phase()) {
            case ALIGN:           return tickAlign(player, move);
            case SETTLE:          return tickSettle(w, player, move);
            case RUN_UP:          return tickRunUp(w, player, move);
            case AIR_AROUND_WALL: return tickAir(w, player, move);
            case LAND_VALIDATE:   return tickLanding(player, move);
            default: lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL;
        }
    }

    private TickResult tickAlign(EntityPlayerSP player, Protocol.Move move) {
        if (!player.onGround) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (Math.abs(player.getEntityBoundingBox().minY - move.entry.y) > 0.35) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        double dx = player.posX - neoGeometry.alignmentX, dz = player.posZ - neoGeometry.alignmentZ;
        if (dx * dx + dz * dz <= 0.01) { neoPhases.transition(NeoPhaseController.Phase.SETTLE); lastFrame = holdSneak(player.rotationYaw); return TickResult.CONTINUE; }
        float desiredYaw = MovementSimulator.yawTo(player.posX, player.posZ, neoGeometry.alignmentX, neoGeometry.alignmentZ);
        float turnedYaw = smoothTurnToward(player.rotationYaw, desiredYaw, 12f);
        float yawError = Math.abs(MovementSimulator.wrapDegrees(desiredYaw - player.rotationYaw));
        lastFrame = yawError > 55f ? holdSneak(turnedYaw) : movementFrame(turnedYaw, null, true, 0.0, false, false, true);
        return TickResult.CONTINUE;
    }

    private TickResult tickSettle(WorldClient w, EntityPlayerSP player, Protocol.Move move) {
        if (!player.onGround) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        double hSpeedSq = player.motionX * player.motionX + player.motionZ * player.motionZ;
        neoStableTicks = hSpeedSq <= 9e-4 ? neoStableTicks + 1 : 0;
        if (neoStableTicks < 2) { lastFrame = holdSneak(player.rotationYaw); return TickResult.CONTINUE; }
        neoPlan = simulator.findNeo(w, player, move, neoGeometry);
        if (neoPlan == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        neoScheduleArmed = false;
        neoPhases.transition(NeoPhaseController.Phase.RUN_UP);
        lastFrame = holdSneak(smoothTurnToward(player.rotationYaw, neoPlan.approachYaw, 12f));
        return TickResult.CONTINUE;
    }

    private TickResult tickRunUp(WorldClient w, EntityPlayerSP player, Protocol.Move move) {
        if (neoLaunched) {
            if (!player.onGround) { neoWasAirborne = true; neoPhases.transition(NeoPhaseController.Phase.AIR_AROUND_WALL); return tickAir(w, player, move); }
            lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL;
        }
        if (!player.onGround) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        float turnedYaw = smoothTurnToward(player.rotationYaw, neoPlan.approachYaw, 12f);
        float yawError = Math.abs(MovementSimulator.wrapDegrees(neoPlan.approachYaw - player.rotationYaw));
        if (!neoScheduleArmed) {
            if (yawError > 0.25f) { lastFrame = holdSneak(turnedYaw); return TickResult.CONTINUE; }
            MovementSimulator.NeoPlan refined = simulator.findNeo(w, player, move, neoGeometry);
            if (refined == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            neoPlan = refined;
            if (Math.abs(MovementSimulator.wrapDegrees(neoPlan.approachYaw - player.rotationYaw)) > 0.25f) { lastFrame = holdSneak(smoothTurnToward(player.rotationYaw, neoPlan.approachYaw, 12f)); return TickResult.CONTINUE; }
            neoPlanTicks = 0; neoScheduleArmed = true;
        }
        MovementSimulator.StepResult probe = simulator.probeNeoRunUp(w, player, neoPlan.approachYaw);
        if (!probe.valid) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (probe.state.collidedHorizontally) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        boolean jump = !probe.state.onGround;
        if (!jump && neoPlanTicks > 12) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        neoLaunched = jump; neoPlanTicks++;
        lastFrame = movementFrame(neoPlan.approachYaw, null, true, 0.0, jump, true, false);
        return TickResult.CONTINUE;
    }

    private TickResult tickAir(WorldClient w, EntityPlayerSP player, Protocol.Move move) {
        if (player.onGround) { neoPhases.transition(NeoPhaseController.Phase.LAND_VALIDATE); return tickLanding(player, move); }
        if (player.getEntityBoundingBox().minY < move.exit.y - 2.0) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        MovementSimulator.NeoAirPlan recovery = simulator.findNeoAir(w, player, move, neoGeometry, neoPlan.approachYaw, neoPlan, neoPlanTicks, neoTurnStarted, neoStrafeStarted);
        if (recovery == null) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        neoTurnStarted = recovery.turnStarted; neoStrafeStarted = recovery.strafeStarted; neoPlanTicks++;
        boolean fwd = recovery.forward > 0.05, back = recovery.forward < -0.05;
        boolean left = recovery.strafe > 0.05, right = recovery.strafe < -0.05;
        lastFrame = new InputFrame(fwd, back, left, right, false, false, fwd, false, false, recovery.yaw, null);
        return TickResult.CONTINUE;
    }

    private TickResult tickLanding(EntityPlayerSP player, Protocol.Move move) {
        if (!neoWasAirborne) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        if (groundedInTargetBlock(player, move.exit)) { lastFrame = InputFrame.IDLE; return TickResult.COMPLETE; }
        if (player.onGround) {
            MovementSimulator.SimState landed = new MovementSimulator.SimState(player.getEntityBoundingBox(), player.motionX, player.motionY, player.motionZ, true);
            if (!MovementSimulator.landedOnNeoTarget(landed, move.exit)) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
            float desiredYaw = MovementSimulator.yawTo(player.posX, player.posZ, move.exit.x, move.exit.z);
            float turnedYaw = smoothTurnToward(player.rotationYaw, desiredYaw, 12f);
            float yawError = Math.abs(MovementSimulator.wrapDegrees(desiredYaw - player.rotationYaw));
            lastFrame = yawError > 55f ? holdSneak(turnedYaw) : movementFrame(turnedYaw, null, true, 0.0, false, false, true);
            return TickResult.CONTINUE;
        }
        if (neoPhases.phaseTicks() >= 2) { lastFrame = InputFrame.IDLE; return TickResult.ERROR_CANCEL; }
        lastFrame = InputFrame.IDLE; return TickResult.CONTINUE;
    }

    @Override protected void reset() {
        super.reset();
        neoGeometry = null; neoPhases = null; neoPlan = null; neoPlanTicks = 0; neoStableTicks = 0;
        neoLaunched = false; neoWasAirborne = false; neoScheduleArmed = false;
        neoTurnStarted = false; neoStrafeStarted = false;
    }
}
