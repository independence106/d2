/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.block.BlockAnvil
 *  net.minecraft.block.BlockBed
 *  net.minecraft.block.BlockButton
 *  net.minecraft.block.BlockDoor
 *  net.minecraft.block.BlockFalling
 *  net.minecraft.block.BlockFenceGate
 *  net.minecraft.block.BlockLever
 *  net.minecraft.block.BlockTrapDoor
 *  net.minecraft.block.BlockWorkbench
 *  net.minecraft.block.state.IBlockState
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.entity.Entity
 *  net.minecraft.entity.player.EntityPlayer
 *  net.minecraft.init.Blocks
 *  net.minecraft.item.ItemStack
 *  net.minecraft.util.AxisAlignedBB
 *  net.minecraft.util.BlockPos
 *  net.minecraft.util.EnumFacing
 *  net.minecraft.util.MovingObjectPosition
 *  net.minecraft.util.MovingObjectPosition$MovingObjectType
 *  net.minecraft.util.Vec3
 *  net.minecraft.world.World
 */
package com.dino.interaction;

import com.dino.PlannerStateIds;
import com.dino.ScaffoldInventory;
import com.dino.exec.MovementSimulator;
import com.dino.interaction.ServerBlockAckTracker;
import com.dino.protocol.Protocol;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAnvil;
import net.minecraft.block.BlockBed;
import net.minecraft.block.BlockButton;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockLever;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.BlockWorkbench;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

public final class BlockInteractionController {
    private static final double MAX_REACH = 4.5;
    private static final int PLACE_TIMEOUT_TICKS = 40;
    private static final int BREAK_TIMEOUT_CAP = 240;
    private static final int ALIGNMENT_ALLOWANCE_TICKS = 40;
    private final Minecraft minecraft;
    private final ServerBlockAckTracker acknowledgements;
    private Protocol.BlockAction action;
    private BlockPos position;
    private EnumFacing face;
    private Vec3 hit;
    private Look look;
    private Result result = Result.IDLE;
    private String failureReason = "";
    private int ticks;
    private int timeoutTicks;
    private int originalSlot = -1;
    private boolean operationStarted;
    private long acknowledgementWatermark;
    private long acknowledgementGeneration;

    public BlockInteractionController(Minecraft minecraft) {
        this(minecraft, ServerBlockAckTracker.GLOBAL);
    }

    BlockInteractionController(Minecraft minecraft, ServerBlockAckTracker acknowledgements) {
        this.minecraft = minecraft;
        this.acknowledgements = acknowledgements;
    }

    public Result begin(Protocol.BlockAction nextAction) {
        this.cancel();
        this.action = nextAction;
        EntityPlayerSP player = this.minecraft.thePlayer;
        WorldClient world = this.minecraft.theWorld;
        if (this.action == null || player == null || world == null || this.minecraft.playerController == null) {
            return this.fail("interaction requires a live player and world");
        }
        this.position = BlockInteractionController.blockPosition(this.action.pos);
        if (this.position == null) {
            return this.fail("interaction position is not an exact block coordinate");
        }
        int currentState = BlockInteractionController.stateId(world, this.position);
        if (currentState == this.action.resultStateId) {
            return this.fail("interaction result already exists; replan from authoritative state");
        }
        if (currentState != this.action.expectedStateId) {
            return this.fail("interaction target state changed before execution");
        }
        this.acknowledgementGeneration = this.acknowledgements.generation();
        this.acknowledgementWatermark = this.acknowledgements.watermark();
        this.originalSlot = player.inventory.currentItem;
        switch (this.action.kind) {
            case BREAK: {
                if (this.prepareBreak(player, world)) break;
                return this.result;
            }
            case PLACE: {
                if (this.preparePlace(player, world)) break;
                return this.result;
            }
            default: {
                return this.fail("unsupported block interaction " + (Object)((Object)this.action.kind));
            }
        }
        this.result = Result.RUNNING;
        return this.result;
    }

    public Result tick() {
        if (this.result != Result.RUNNING) {
            return this.result;
        }
        EntityPlayerSP player = this.minecraft.thePlayer;
        WorldClient world = this.minecraft.theWorld;
        if (player == null || world == null || this.minecraft.playerController == null) {
            return this.fail("world or player disappeared during interaction");
        }
        if (this.acknowledgements.generation() != this.acknowledgementGeneration) {
            return this.fail("world changed during block interaction");
        }
        ++this.ticks;
        Integer authoritativeState = this.acknowledgements.latestStateAfter(this.position, this.acknowledgementWatermark);
        if (authoritativeState != null) {
            if (authoritativeState == this.action.resultStateId) {
                return this.succeed();
            }
            if (this.operationStarted) {
                return this.fail("server rejected or replaced the planned block mutation");
            }
            this.acknowledgementWatermark = this.acknowledgements.watermark();
        }
        int currentState = BlockInteractionController.stateId(world, this.position);
        if (!this.operationStarted && currentState != this.action.expectedStateId) {
            return this.fail("interaction target changed before the server operation started");
        }
        if (this.ticks > this.timeoutTicks + 40) {
            return this.fail((Object)((Object)this.action.kind) + " was not acknowledged within its tick bound");
        }
        if (!BlockInteractionController.isAligned(player, this.look, 5.0f)) {
            return this.result;
        }
        switch (this.action.kind) {
            case BREAK: {
                this.tickBreak(player, world);
                break;
            }
            case PLACE: {
                this.tickPlace(player, world);
                break;
            }
            default: {
                return this.fail("unsupported block interaction " + (Object)((Object)this.action.kind));
            }
        }
        return this.result;
    }

    public Result result() {
        return this.result;
    }

    public Look look() {
        return this.look;
    }

    public Protocol.BlockAction action() {
        return this.action;
    }

    public String failureReason() {
        return this.failureReason;
    }

    public boolean isActive() {
        return this.result == Result.RUNNING;
    }

    public boolean requiresSneak() {
        return this.isActive() && this.action.kind == Protocol.ActionKind.PLACE;
    }

    public void cancel() {
        if (this.operationStarted && this.action != null && this.action.kind == Protocol.ActionKind.BREAK && this.minecraft.playerController != null) {
            this.minecraft.playerController.resetBlockRemoving();
        }
        this.restoreSlot();
        this.action = null;
        this.position = null;
        this.face = null;
        this.hit = null;
        this.look = null;
        this.result = Result.IDLE;
        this.failureReason = "";
        this.ticks = 0;
        this.timeoutTicks = 0;
        this.operationStarted = false;
        this.acknowledgementWatermark = 0L;
        this.acknowledgementGeneration = 0L;
    }

    private boolean prepareBreak(EntityPlayerSP player, WorldClient world) {
        float damagePerTick;
        IBlockState state = world.getBlockState(this.position);
        Block block = state.getBlock();
        if (block.getBlockHardness((World)world, this.position) < 0.0f) {
            this.fail("refusing to break an unbreakable block");
            return false;
        }
        if (block.getMaterial().isLiquid()) {
            this.fail("refusing to break a liquid block");
            return false;
        }
        if (BlockInteractionController.unsafeBreakTarget(world, this.position, state)) {
            this.fail("refusing to break an interactive, unstable, or dangerous block");
            return false;
        }
        int bestSlot = BlockInteractionController.bestToolSlot(player, block);
        if (bestSlot >= 0) {
            this.selectSlot(player, bestSlot);
        }
        if (!((damagePerTick = block.getPlayerRelativeBlockHardness((EntityPlayer)player, (World)world, this.position)) > 0.0f)) {
            this.fail("selected tool cannot make progress breaking the block");
            return false;
        }
        int predicted = (int)Math.ceil(1.0 / (double)damagePerTick);
        if (predicted > 240) {
            this.fail("block would exceed the bounded break-time limit");
            return false;
        }
        this.timeoutTicks = Math.max(20, Math.min(240, predicted + 30));
        Vec3 target = new Vec3((double)this.position.getX() + 0.5, (double)this.position.getY() + 0.5, (double)this.position.getZ() + 0.5);
        MovingObjectPosition trace = this.visibleTrace(player, world, target);
        if (trace == null || trace.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || !this.position.equals((Object)trace.getBlockPos()) || trace.sideHit == null) {
            this.fail("break target is outside reach or not visible");
            return false;
        }
        this.face = trace.sideHit;
        this.hit = trace.hitVec;
        this.look = BlockInteractionController.lookAt(player, this.hit == null ? target : this.hit);
        return true;
    }

    private boolean preparePlace(EntityPlayerSP player, WorldClient world) {
        Block placedBlock;
        IBlockState current = world.getBlockState(this.position);
        if (!current.getBlock().isReplaceable((World)world, this.position)) {
            this.fail("placement target is no longer replaceable");
            return false;
        }
        int slot = ScaffoldInventory.findHotbarSlot(player, this.action.resultStateId);
        if (slot < 0) {
            this.fail("the planned scaffold state is no longer in the hotbar");
            return false;
        }
        IBlockState placedState = PlannerStateIds.decode(this.action.resultStateId);
        Block block = placedBlock = placedState == null ? null : placedState.getBlock();
        if (!BlockInteractionController.safeScaffold(placedBlock, placedState)) {
            this.fail("planned placement is not an allowed scaffold block");
            return false;
        }
        AxisAlignedBB targetBox = new AxisAlignedBB((double)this.position.getX(), (double)this.position.getY(), (double)this.position.getZ(), (double)this.position.getX() + 1.0, (double)this.position.getY() + 1.0, (double)this.position.getZ() + 1.0);
        if (player.getEntityBoundingBox().intersectsWith(targetBox)) {
            this.fail("placement would intersect the player");
            return false;
        }
        List entities = world.getEntitiesWithinAABBExcludingEntity((Entity)player, targetBox);
        if (entities != null && !entities.isEmpty()) {
            this.fail("placement would intersect an entity");
            return false;
        }
        Placement placement = this.findPlacement(player, world, this.position);
        if (placement == null) {
            this.fail("no visible solid face can support the placement");
            return false;
        }
        this.selectSlot(player, slot);
        this.face = placement.face;
        this.hit = placement.hit;
        this.look = BlockInteractionController.lookAt(player, this.hit);
        this.timeoutTicks = 40;
        return true;
    }

    private void tickBreak(EntityPlayerSP player, WorldClient world) {
        if (!this.operationStarted) {
            this.acknowledgements.beginMutation(this.position, this.action.expectedStateId);
            if (!this.minecraft.playerController.clickBlock(this.position, this.face)) {
                this.acknowledgements.cancelUnstartedMutation(this.position);
                this.fail("client controller rejected the break start");
                return;
            }
            this.operationStarted = true;
        } else if (BlockInteractionController.stateId(world, this.position) != this.action.resultStateId && !this.minecraft.playerController.onPlayerDamageBlock(this.position, this.face)) {
            this.fail("client controller stopped making break progress");
            return;
        }
        player.swingItem();
    }

    private void tickPlace(EntityPlayerSP player, WorldClient world) {
        if (!this.operationStarted) {
            ItemStack held = player.getHeldItem();
            if (held == null || ScaffoldInventory.findHotbarSlot(player, this.action.resultStateId) != player.inventory.currentItem) {
                this.fail("planned scaffold is no longer selected");
                return;
            }
            this.acknowledgements.beginMutation(this.position, this.action.expectedStateId);
            BlockPos support = this.position.offset(this.face.getOpposite());
            boolean accepted = this.minecraft.playerController.onPlayerRightClick(player, world, held, support, this.face, this.hit);
            if (!accepted) {
                this.acknowledgements.cancelUnstartedMutation(this.position);
                this.fail("client controller rejected the placement");
                return;
            }
            this.operationStarted = true;
            player.swingItem();
        }
    }

    private Placement findPlacement(EntityPlayerSP player, WorldClient world, BlockPos target) {
        for (EnumFacing candidate : EnumFacing.values()) {
            Vec3 hitPoint;
            MovingObjectPosition trace;
            BlockPos support = target.offset(candidate.getOpposite());
            IBlockState supportState = world.getBlockState(support);
            Block supportBlock = supportState.getBlock();
            if (supportBlock.isReplaceable((World)world, support) || supportBlock.getMaterial().isLiquid() || !supportBlock.isFullCube() || supportBlock.hasTileEntity(supportState) || supportBlock.getCollisionBoundingBox((World)world, support, supportState) == null || (trace = this.visibleTrace(player, world, hitPoint = new Vec3((double)support.getX() + 0.5 + (double)candidate.getFrontOffsetX() * 0.5, (double)support.getY() + 0.5 + (double)candidate.getFrontOffsetY() * 0.5, (double)support.getZ() + 0.5 + (double)candidate.getFrontOffsetZ() * 0.5))) == null || trace.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || !support.equals((Object)trace.getBlockPos()) || trace.sideHit != candidate || trace.hitVec == null) continue;
            return new Placement(candidate, trace.hitVec);
        }
        return null;
    }

    private MovingObjectPosition visibleTrace(EntityPlayerSP player, WorldClient world, Vec3 target) {
        Vec3 eye = new Vec3(player.posX, player.posY + (double)player.getEyeHeight(), player.posZ);
        if (eye.distanceTo(target) > 4.5) {
            return null;
        }
        return world.rayTraceBlocks(eye, target, false, true, false);
    }

    private static Look lookAt(EntityPlayerSP player, Vec3 target) {
        double eyeY = player.posY + (double)player.getEyeHeight();
        double dx = target.xCoord - player.posX;
        double dy = target.yCoord - eyeY;
        double dz = target.zCoord - player.posZ;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float)(Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float)(-Math.toDegrees(Math.atan2(dy, horizontal)));
        return new Look(yaw, pitch);
    }

    static boolean isAligned(float actualYaw, float actualPitch, float targetYaw, float targetPitch, float tolerance) {
        return Math.abs(MovementSimulator.wrapDegrees(targetYaw - actualYaw)) <= tolerance && Math.abs(targetPitch - actualPitch) <= tolerance;
    }

    private static boolean isAligned(EntityPlayerSP player, Look target, float tolerance) {
        return target != null && BlockInteractionController.isAligned(player.rotationYaw, player.rotationPitch, target.yaw, target.pitch, tolerance);
    }

    private static int bestToolSlot(EntityPlayerSP player, Block block) {
        int bestSlot = -1;
        float bestSpeed = 1.0f;
        boolean bestHarvest = false;
        for (int slot = 0; slot < 9; ++slot) {
            ItemStack stack = player.inventory.mainInventory[slot];
            if (stack == null || stack.stackSize <= 0 || stack.getItem() == null) continue;
            boolean harvest = stack.getItem().canHarvestBlock(block);
            float speed = stack.getStrVsBlock(block);
            if ((!harvest || bestHarvest) && (harvest != bestHarvest || !(speed > bestSpeed))) continue;
            bestSlot = slot;
            bestSpeed = speed;
            bestHarvest = harvest;
        }
        return bestSlot;
    }

    private static boolean safeScaffold(Block block, IBlockState state) {
        return block != null && (block == Blocks.dirt || block == Blocks.cobblestone) && !(block instanceof BlockFalling) && block.isFullCube() && block.getMaterial().isSolid() && !block.hasTileEntity(state);
    }

    private static boolean unsafeBreakTarget(WorldClient world, BlockPos position, IBlockState state) {
        Block block = state.getBlock();
        Block above = world.getBlockState(position.up()).getBlock();
        AxisAlignedBB collision = block.getCollisionBoundingBox((World)world, position, state);
        return BlockInteractionController.isPlannerExcludedBreakBlockId(Block.getIdFromBlock((Block)block)) || !BlockInteractionController.isBreakGeometryAllowed(block.isFullCube(), block.getMaterial().isSolid(), collision != null) || block.isReplaceable((World)world, position) || block.hasTileEntity(state) || block instanceof BlockFalling || above instanceof BlockFalling || block instanceof BlockAnvil || block instanceof BlockBed || block instanceof BlockButton || block instanceof BlockDoor || block instanceof BlockFenceGate || block instanceof BlockLever || block instanceof BlockTrapDoor || block instanceof BlockWorkbench || block == Blocks.tnt || block == Blocks.web;
    }

    static boolean isBreakGeometryAllowed(boolean fullCube, boolean solid, boolean hasCollision) {
        return fullCube && solid && hasCollision;
    }

    static boolean isPlannerExcludedBreakBlockId(int blockId) {
        switch (blockId) {
            case 7: 
            case 12: 
            case 13: 
            case 23: 
            case 25: 
            case 26: 
            case 29: 
            case 33: 
            case 34: 
            case 36: 
            case 46: 
            case 51: 
            case 52: 
            case 54: 
            case 58: 
            case 61: 
            case 62: 
            case 64: 
            case 68: 
            case 69: 
            case 71: 
            case 77: 
            case 79: 
            case 81: 
            case 84: 
            case 90: 
            case 92: 
            case 93: 
            case 94: 
            case 96: 
            case 97: 
            case 107: 
            case 116: 
            case 117: 
            case 118: 
            case 119: 
            case 120: 
            case 122: 
            case 130: 
            case 137: 
            case 138: 
            case 140: 
            case 143: 
            case 145: 
            case 146: 
            case 149: 
            case 150: 
            case 154: 
            case 158: 
            case 165: 
            case 166: 
            case 176: 
            case 177: {
                return true;
            }
        }
        return false;
    }

    private void selectSlot(EntityPlayerSP player, int slot) {
        if (slot >= 0 && slot < 9 && player.inventory.currentItem != slot) {
            player.inventory.currentItem = slot;
            this.minecraft.playerController.updateController();
        }
    }

    private void restoreSlot() {
        EntityPlayerSP player = this.minecraft.thePlayer;
        if (this.originalSlot >= 0 && this.originalSlot < 9 && player != null && player.inventory.currentItem != this.originalSlot) {
            player.inventory.currentItem = this.originalSlot;
            if (this.minecraft.playerController != null) {
                this.minecraft.playerController.updateController();
            }
        }
        this.originalSlot = -1;
    }

    private Result succeed() {
        if (this.operationStarted && this.action != null && this.action.kind == Protocol.ActionKind.BREAK && this.minecraft.playerController != null) {
            this.minecraft.playerController.resetBlockRemoving();
        }
        this.restoreSlot();
        this.result = Result.SUCCESS;
        return this.result;
    }

    private Result fail(String reason) {
        if (this.operationStarted && this.action != null && this.action.kind == Protocol.ActionKind.BREAK && this.minecraft.playerController != null) {
            this.minecraft.playerController.resetBlockRemoving();
        }
        this.restoreSlot();
        this.failureReason = reason == null ? "interaction failed" : reason;
        this.result = Result.FAILED;
        return this.result;
    }

    private static int stateId(WorldClient world, BlockPos position) {
        return PlannerStateIds.encode(world.getBlockState(position));
    }

    private static BlockPos blockPosition(Protocol.Vec value) {
        if (value == null || value.x != Math.floor(value.x) || value.y != Math.floor(value.y) || value.z != Math.floor(value.z)) {
            return null;
        }
        return new BlockPos((int)value.x, (int)value.y, (int)value.z);
    }

    private static final class Placement {
        final EnumFacing face;
        final Vec3 hit;

        Placement(EnumFacing face, Vec3 hit) {
            this.face = face;
            this.hit = hit;
        }
    }

    public static final class Look {
        public final float yaw;
        public final float pitch;

        Look(float yaw, float pitch) {
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }

    public static enum Result {
        IDLE,
        RUNNING,
        SUCCESS,
        FAILED;

    }
}

