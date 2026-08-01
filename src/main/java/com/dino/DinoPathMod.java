/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.state.IBlockState
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.multiplayer.WorldClient
 *  net.minecraft.util.BlockPos
 *  net.minecraft.util.ChatComponentText
 *  net.minecraft.util.IChatComponent
 *  net.minecraftforge.client.event.EntityViewRenderEvent$CameraSetup
 *  net.minecraftforge.client.event.RenderWorldLastEvent
 *  net.minecraftforge.common.MinecraftForge
 *  net.minecraftforge.event.world.ChunkEvent$Load
 *  net.minecraftforge.event.world.ChunkEvent$Unload
 *  net.minecraftforge.event.world.WorldEvent$Unload
 *  net.minecraftforge.fml.common.FMLCommonHandler
 *  net.minecraftforge.fml.common.Mod
 *  net.minecraftforge.fml.common.Mod$EventHandler
 *  net.minecraftforge.fml.common.event.FMLInitializationEvent
 *  net.minecraftforge.fml.common.event.FMLPreInitializationEvent
 *  net.minecraftforge.fml.common.eventhandler.SubscribeEvent
 *  net.minecraftforge.fml.common.gameevent.TickEvent$ClientTickEvent
 *  net.minecraftforge.fml.common.gameevent.TickEvent$Phase
 *  net.minecraftforge.fml.common.network.FMLNetworkEvent$ClientDisconnectionFromServerEvent
 */
package com.dino;

import com.dino.CameraSmoother;
import com.dino.ClientCommands;
import com.dino.NavigationService;
import com.dino.PathRenderer;
import com.dino.PlannerStateIds;
import com.dino.SafeChat;
import com.dino.interaction.ServerBlockAckTracker;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;

@Mod(modid="dinopathlite", name="DinoPath Lite", version="0.2.17", clientSideOnly=true, acceptedMinecraftVersions="[1.8.9]")
public final class DinoPathMod {
    public static final String MOD_ID = "dinopathlite";
    private static NavigationService navigation;
    private PathRenderer renderer;
    private CameraSmoother cameraSmoother;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        navigation = new NavigationService(Minecraft.getMinecraft());
        this.renderer = new PathRenderer(navigation);
        this.cameraSmoother = new CameraSmoother();
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register((Object)this);
        FMLCommonHandler.instance().bus().register((Object)this);
        ClientCommands.register(navigation);
        navigation.start();
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable(){

            @Override
            public void run() {
                if (navigation != null) {
                    navigation.shutdown();
                }
            }
        }, "DinoPath-Shutdown"));
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (navigation == null) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            navigation.tickStart();
        } else {
            navigation.tickEnd();
        }
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        if (this.renderer != null) {
            this.renderer.render(event);
        }
    }

    @SubscribeEvent
    public void onCameraSetup(EntityViewRenderEvent.CameraSetup event) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (this.cameraSmoother != null && event.entity == minecraft.thePlayer) {
            this.cameraSmoother.apply(event, navigation != null && navigation.isExecutingPath());
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (navigation != null && event.world instanceof WorldClient) {
            navigation.onChunkLoad((WorldClient)event.world, event.getChunk());
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (navigation != null && event.world instanceof WorldClient) {
            navigation.onChunkUnload((WorldClient)event.world, event.getChunk());
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (navigation != null && event.world == Minecraft.getMinecraft().theWorld) {
            navigation.onWorldUnload();
            if (this.cameraSmoother != null) {
                this.cameraSmoother.reset();
            }
        }
    }

    @SubscribeEvent
    public void onDisconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (navigation != null) {
            navigation.onWorldUnload();
        }
    }

    public static void onAuthoritativeBlockChanged(BlockPos position, IBlockState state) {
        if (position == null || state == null) {
            return;
        }
        int stateId = PlannerStateIds.encode(state);
        if (stateId >= 0) {
            ServerBlockAckTracker.GLOBAL.record(position, stateId);
        }
        WorldClient world = Minecraft.getMinecraft().theWorld;
        if (navigation != null && world != null) {
            navigation.onBlockChanged(world, position, state);
        }
    }

    public static void onAuthoritativeChunkDataApplied(int chunkX, int chunkZ, int sectionMask, boolean fullChunk) {
        WorldClient world = Minecraft.getMinecraft().theWorld;
        if (navigation != null && world != null) {
            navigation.onChunkDataApplied(world, chunkX, chunkZ, sectionMask, fullChunk);
        }
    }

    public static void message(String text) {
        text = SafeChat.sanitize(text);
        if (Minecraft.getMinecraft().thePlayer != null) {
            Minecraft.getMinecraft().thePlayer.addChatMessage((IChatComponent)new ChatComponentText("\u00a7b[DinoPath] \u00a77" + text));
        }
    }
}

