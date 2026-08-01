/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.init.Blocks
 *  net.minecraft.item.Item
 *  net.minecraft.item.ItemStack
 */
package com.dino;

import com.dino.PlannerStateIds;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

public final class ScaffoldInventory {
    private static final int CREATIVE_BUDGET = 256;

    private ScaffoldInventory() {
    }

    public static Snapshot scan(EntityPlayerSP player) {
        if (player == null) {
            return new Snapshot(0, 0);
        }
        HashMap<Integer, Integer> counts = new HashMap<Integer, Integer>();
        for (int slot = 0; slot < 9; ++slot) {
            ItemStack stack = player.inventory.mainInventory[slot];
            int stateId = ScaffoldInventory.stateId(stack);
            if (stateId == 0 || stack == null || stack.stackSize <= 0) continue;
            Integer previous = (Integer)counts.get(stateId);
            counts.put(stateId, (previous == null ? 0 : previous) + stack.stackSize);
        }
        int chosenState = 0;
        int chosenCount = 0;
        for (Map.Entry entry : counts.entrySet()) {
            int stateId = (Integer)entry.getKey();
            int count = (Integer)entry.getValue();
            if (count <= chosenCount && (count != chosenCount || stateId >= chosenState)) continue;
            chosenState = stateId;
            chosenCount = count;
        }
        if (chosenCount > 0 && player.capabilities.isCreativeMode) {
            chosenCount = 256;
        }
        return new Snapshot(chosenCount, chosenState);
    }

    public static int findHotbarSlot(EntityPlayerSP player, int stateId) {
        if (player == null || stateId <= 0) {
            return -1;
        }
        for (int slot = 0; slot < 9; ++slot) {
            ItemStack stack = player.inventory.mainInventory[slot];
            if (stack == null || stack.stackSize <= 0 || ScaffoldInventory.stateId(stack) != stateId) continue;
            return slot;
        }
        return -1;
    }

    private static int stateId(ItemStack stack) {
        if (stack == null || stack.getItem() == null) {
            return 0;
        }
        Block block = Block.getBlockFromItem((Item)stack.getItem());
        if (block != Blocks.dirt && block != Blocks.cobblestone) {
            return 0;
        }
        try {
            int stateId = PlannerStateIds.encode(block.getStateFromMeta(stack.getMetadata()));
            return stateId < 0 ? 0 : stateId;
        }
        catch (RuntimeException ignored) {
            return 0;
        }
    }

    public static final class Snapshot {
        public final int count;
        public final int stateId;

        private Snapshot(int count, int stateId) {
            this.count = count;
            this.stateId = stateId;
        }
    }
}

