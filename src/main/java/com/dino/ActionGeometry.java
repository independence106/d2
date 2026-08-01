/*
 * Decompiled with CFR 0.152.
 */
package com.dino;

import com.dino.protocol.Protocol;

final class ActionGeometry {
    private static final double PLAYER_HALF_WIDTH = 0.3;
    private static final double PLAYER_HEIGHT = 1.8;

    private ActionGeometry() {
    }

    static boolean breakIntersectsMovement(Protocol.Move move, Protocol.Vec block) {
        if (move.kind == Protocol.MovementKind.STRAIGHT_DOWN) {
            return ActionGeometry.floor(block.x) == ActionGeometry.floor(move.entry.x) && ActionGeometry.floor(block.z) == ActionGeometry.floor(move.entry.z) && block.y < Math.floor(move.entry.y) && block.y >= Math.floor(move.exit.y);
        }
        switch (move.kind) {
            case WALK: 
            case DIAGONAL_WALK: 
            case ASCEND: 
            case DROP: {
                break;
            }
            default: {
                return false;
            }
        }
        double blockMinX = block.x;
        double blockMinY = block.y;
        double blockMinZ = block.z;
        double blockMaxX = block.x + 1.0;
        double blockMaxY = block.y + 1.0;
        double blockMaxZ = block.z + 1.0;
        for (int sample = 0; sample <= 24; ++sample) {
            double progress = (double)sample / 24.0;
            double centerX = ActionGeometry.lerp(move.entry.x, move.exit.x, progress);
            double feetY = ActionGeometry.lerp(move.entry.y, move.exit.y, progress);
            double centerZ = ActionGeometry.lerp(move.entry.z, move.exit.z, progress);
            if (!(centerX + 0.3 > blockMinX) || !(centerX - 0.3 < blockMaxX) || !(feetY + 1.8 > blockMinY) || !(feetY < blockMaxY) || !(centerZ + 0.3 > blockMinZ) || !(centerZ - 0.3 < blockMaxZ)) continue;
            return true;
        }
        return false;
    }

    static boolean isPlacementForMovement(Protocol.Move move, Protocol.Vec block) {
        int x = (int)block.x;
        int y = (int)block.y;
        int z = (int)block.z;
        if (move.kind == Protocol.MovementKind.BRIDGE) {
            return x == ActionGeometry.floor(move.exit.x) && y == ActionGeometry.floor(move.exit.y) - 1 && z == ActionGeometry.floor(move.exit.z);
        }
        if (move.kind == Protocol.MovementKind.TOWER) {
            return x == ActionGeometry.floor(move.entry.x) && y == ActionGeometry.floor(move.entry.y) && z == ActionGeometry.floor(move.entry.z);
        }
        return false;
    }

    static Protocol.AvoidEdge canonicalAvoid(Protocol.Move move) {
        return new Protocol.AvoidEdge(move.kind, ActionGeometry.canonicalEndpoint(move.entry), ActionGeometry.canonicalEndpoint(move.exit), move.side);
    }

    private static Protocol.Vec canonicalEndpoint(Protocol.Vec value) {
        return new Protocol.Vec((double)ActionGeometry.floor(value.x) + 0.5, (double)Math.round(value.y * 16.0) / 16.0, (double)ActionGeometry.floor(value.z) + 0.5);
    }

    private static double lerp(double from, double to, double progress) {
        return from + (to - from) * progress;
    }

    private static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }
}

