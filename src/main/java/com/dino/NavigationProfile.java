/*
 * Decompiled with CFR 0.152.
 */
package com.dino;

import com.dino.protocol.Protocol;
import java.util.Locale;

public enum NavigationProfile {
    BASIC("basic", false, false, false, false, false),
    TRAVERSE("traverse", true, true, true, true, false),
    BUILD("build", true, true, true, true, true);

    private final String commandName;
    private final boolean parkour;
    private final boolean neo;
    private final boolean swim;
    private final boolean climb;
    private final boolean mutation;

    private NavigationProfile(String commandName, boolean parkour, boolean neo, boolean swim, boolean climb, boolean mutation) {
        this.commandName = commandName;
        this.parkour = parkour;
        this.neo = neo;
        this.swim = swim;
        this.climb = climb;
        this.mutation = mutation;
    }

    public String commandName() {
        return this.commandName;
    }

    public Protocol.Options options(int scaffoldCount, int scaffoldStateId, boolean following) {
        boolean allowMutation = this.mutation && !following;
        int usableScaffolds = allowMutation ? Math.max(0, scaffoldCount) : 0;
        int usableStateId = allowMutation ? scaffoldStateId : 0;
        boolean allowSprintJump = this == TRAVERSE || this == BUILD;
        return new Protocol.Options(this.parkour, this.neo, this.swim, this.climb, allowMutation, allowMutation, allowMutation, allowMutation, allowSprintJump, usableScaffolds, usableStateId);
    }

    public static NavigationProfile parse(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.toLowerCase(Locale.ROOT);
        for (NavigationProfile profile : NavigationProfile.values()) {
            if (!profile.commandName.equals(normalized)) continue;
            return profile;
        }
        return null;
    }
}

