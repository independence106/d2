/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.client.settings.GameSettings
 *  net.minecraft.client.settings.KeyBinding
 */
package com.dino.exec;

import com.dino.exec.InputFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;

public final class ClientInput {
    private final Minecraft minecraft;

    public ClientInput(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    public void apply(InputFrame frame) {
        GameSettings settings = this.minecraft.gameSettings;
        ClientInput.set(settings.keyBindForward, frame.forward);
        ClientInput.set(settings.keyBindBack, frame.back);
        ClientInput.set(settings.keyBindLeft, frame.left);
        ClientInput.set(settings.keyBindRight, frame.right);
        ClientInput.set(settings.keyBindJump, frame.jump);
        ClientInput.set(settings.keyBindSneak, frame.sneak);
        ClientInput.set(settings.keyBindSprint, frame.sprint);
        ClientInput.set(settings.keyBindUseItem, frame.use);
        ClientInput.set(settings.keyBindAttack, frame.attack);
        EntityPlayerSP player = this.minecraft.thePlayer;
        if (player != null) {
            if (frame.yaw != null && ClientInput.isFinite(frame.yaw.floatValue())) {
                player.rotationYaw = frame.yaw.floatValue();
            }
            if (frame.pitch != null && ClientInput.isFinite(frame.pitch.floatValue())) {
                player.rotationPitch = ClientInput.clamp(frame.pitch.floatValue(), -90.0f, 90.0f);
            }
            player.setSprinting(frame.sprint);
            player.setSneaking(frame.sneak);
        }
    }

    public void releaseAll() {
        this.apply(InputFrame.IDLE);
    }

    private static void set(KeyBinding binding, boolean pressed) {
        KeyBinding.setKeyBindState((int)binding.getKeyCode(), (boolean)pressed);
    }

    private static boolean isFinite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}

