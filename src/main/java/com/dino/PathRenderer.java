/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.client.renderer.GlStateManager
 *  net.minecraft.client.renderer.Tessellator
 *  net.minecraft.client.renderer.WorldRenderer
 *  net.minecraft.client.renderer.vertex.DefaultVertexFormats
 *  net.minecraftforge.client.event.RenderWorldLastEvent
 *  org.lwjgl.opengl.GL11
 */
package com.dino;

import com.dino.NavigationService;
import com.dino.protocol.Protocol;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import org.lwjgl.opengl.GL11;

final class PathRenderer {
    private final NavigationService navigation;

    PathRenderer(NavigationService navigation) {
        this.navigation = navigation;
    }

    void render(RenderWorldLastEvent event) {
        Protocol.Path path = this.navigation.renderedPath();
        EntityPlayerSP player = Minecraft.getMinecraft().thePlayer;
        if (path == null || player == null || path.moves.isEmpty()) {
            return;
        }
        int index = Math.max(0, Math.min(this.navigation.renderedMoveIndex(), path.moves.size() - 1));
        float partial = event.partialTicks;
        double cameraX = player.lastTickPosX + (player.posX - player.lastTickPosX) * (double)partial;
        double cameraY = player.lastTickPosY + (player.posY - player.lastTickPosY) * (double)partial;
        double cameraZ = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * (double)partial;
        GlStateManager.pushMatrix();
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate((int)770, (int)771, (int)1, (int)0);
        GlStateManager.disableDepth();
        GlStateManager.depthMask((boolean)false);
        GL11.glLineWidth((float)2.5f);
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer renderer = tessellator.getWorldRenderer();
        renderer.begin(3, DefaultVertexFormats.POSITION_COLOR);
        Protocol.Move first = path.moves.get(index);
        PathRenderer.vertex(renderer, first.entry, cameraX, cameraY, cameraZ, 64, 220, 255, 210);
        for (int i = index; i < path.moves.size(); ++i) {
            int alpha = i == index ? 255 : 190;
            PathRenderer.vertex(renderer, path.moves.get((int)i).exit, cameraX, cameraY, cameraZ, 64, 255, 150, alpha);
        }
        tessellator.draw();
        GlStateManager.depthMask((boolean)true);
        GlStateManager.enableDepth();
        GlStateManager.disableBlend();
        GlStateManager.enableLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.popMatrix();
    }

    private static void vertex(WorldRenderer renderer, Protocol.Vec point, double cameraX, double cameraY, double cameraZ, int red, int green, int blue, int alpha) {
        renderer.pos(point.x - cameraX, point.y + 0.08 - cameraY, point.z - cameraZ).color(red, green, blue, alpha).endVertex();
    }
}

