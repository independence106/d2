/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.block.state.IBlockState
 */
package com.dino;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;

public final class PlannerStateIds {
    public static final int MAX_STATE_ID = 65535;

    private PlannerStateIds() {
    }

    public static int encode(IBlockState state) {
        int metadata;
        if (state == null || state.getBlock() == null) {
            return -1;
        }
        Block block = state.getBlock();
        int blockId = Block.getIdFromBlock((Block)block);
        try {
            metadata = block.getMetaFromState(state);
        }
        catch (RuntimeException ignored) {
            return -1;
        }
        return PlannerStateIds.canonicalId(blockId, metadata);
    }

    static int canonicalId(int blockId, int metadata) {
        if (blockId < 0 || blockId > 4095 || metadata < 0 || metadata > 15) {
            return -1;
        }
        int stateId = blockId << 4 | metadata;
        return stateId <= 65535 ? stateId : -1;
    }

    public static IBlockState decode(int stateId) {
        IBlockState state;
        if (stateId < 0 || stateId > 65535) {
            return null;
        }
        Block block = Block.getBlockById((int)(stateId >> 4));
        if (block == null) {
            return null;
        }
        try {
            state = block.getStateFromMeta(stateId & 0xF);
        }
        catch (RuntimeException ignored) {
            return null;
        }
        return PlannerStateIds.encode(state) == stateId ? state : null;
    }
}

