/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.network.NetHandlerPlayClient
 *  net.minecraft.init.Blocks
 *  net.minecraft.network.play.server.S21PacketChunkData
 *  net.minecraft.network.play.server.S22PacketMultiBlockChange
 *  net.minecraft.network.play.server.S22PacketMultiBlockChange$BlockUpdateData
 *  net.minecraft.network.play.server.S23PacketBlockChange
 *  net.minecraft.network.play.server.S27PacketExplosion
 *  net.minecraft.util.BlockPos
 */
package com.dino.mixin;

import com.dino.DinoPathMod;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.init.Blocks;
import net.minecraft.network.play.server.S21PacketChunkData;
import net.minecraft.network.play.server.S22PacketMultiBlockChange;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S27PacketExplosion;
import net.minecraft.util.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value={NetHandlerPlayClient.class})
public abstract class NetHandlerPlayClientMixin {
    @Inject(method={"handleChunkData"}, at={@At(value="RETURN")})
    private void dinopath$afterChunkData(S21PacketChunkData packet, CallbackInfo callback) {
        if (packet.func_149274_i() && packet.getExtractedSize() == 0) {
            return;
        }
        DinoPathMod.onAuthoritativeChunkDataApplied(packet.getChunkX(), packet.getChunkZ(), packet.getExtractedSize(), packet.func_149274_i());
    }

    @Inject(method={"handleBlockChange"}, at={@At(value="RETURN")})
    private void dinopath$afterBlockChange(S23PacketBlockChange packet, CallbackInfo callback) {
        DinoPathMod.onAuthoritativeBlockChanged(packet.getBlockPosition(), packet.getBlockState());
    }

    @Inject(method={"handleMultiBlockChange"}, at={@At(value="RETURN")})
    private void dinopath$afterMultiBlockChange(S22PacketMultiBlockChange packet, CallbackInfo callback) {
        for (S22PacketMultiBlockChange.BlockUpdateData update : packet.getChangedBlocks()) {
            DinoPathMod.onAuthoritativeBlockChanged(update.getPos(), update.getBlockState());
        }
    }

    @Inject(method={"handleExplosion"}, at={@At(value="RETURN")})
    private void dinopath$afterExplosion(S27PacketExplosion packet, CallbackInfo callback) {
        for (BlockPos position : packet.getAffectedBlockPositions()) {
            DinoPathMod.onAuthoritativeBlockChanged(position, Blocks.air.getDefaultState());
        }
    }
}

