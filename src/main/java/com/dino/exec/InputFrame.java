/*
 * Decompiled with CFR 0.152.
 */
package com.dino.exec;

public final class InputFrame {
    public static final InputFrame IDLE = new InputFrame(false, false, false, false, false, false, false, false, false, null, null);
    public final boolean forward;
    public final boolean back;
    public final boolean left;
    public final boolean right;
    public final boolean jump;
    public final boolean sneak;
    public final boolean sprint;
    public final boolean use;
    public final boolean attack;
    public final Float yaw;
    public final Float pitch;

    public InputFrame(boolean forward, boolean back, boolean left, boolean right, boolean jump, boolean sneak, boolean sprint, boolean use, Float yaw) {
        this(forward, back, left, right, jump, sneak, sprint, use, false, yaw, null);
    }

    public InputFrame(boolean forward, boolean back, boolean left, boolean right, boolean jump, boolean sneak, boolean sprint, boolean use, boolean attack, Float yaw, Float pitch) {
        this.forward = forward;
        this.back = back;
        this.left = left;
        this.right = right;
        this.jump = jump;
        this.sneak = sneak;
        this.sprint = sprint;
        this.use = use;
        this.attack = attack;
        this.yaw = yaw;
        this.pitch = pitch;
    }

    public static InputFrame forward(float yaw, boolean jump, boolean sprint) {
        return new InputFrame(true, false, false, false, jump, false, sprint, false, false, Float.valueOf(yaw), null);
    }

    public static InputFrame face(float yaw) {
        return new InputFrame(false, false, false, false, false, false, false, false, false, Float.valueOf(yaw), null);
    }

    public static InputFrame look(float yaw, float pitch) {
        return new InputFrame(false, false, false, false, false, false, false, false, false, Float.valueOf(yaw), Float.valueOf(pitch));
    }
}

