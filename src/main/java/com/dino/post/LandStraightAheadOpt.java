package com.dino.post;

import com.dino.protocol.Protocol;
import java.util.List;

public class LandStraightAheadOpt extends MovementOptimizer {
    @Override
    public int identEndOpt(int startIndex, List<Protocol.Move> path) {
        Protocol.Move first = path.get(startIndex);
        Protocol.MovementKind kind = first.kind;
        if (kind != Protocol.MovementKind.WALK && kind != Protocol.MovementKind.DIAGONAL_WALK) return startIndex;
        long firstFloorY = (long) Math.floor(first.exit.y);
        int end = startIndex;
        Protocol.Move prev = first;
        for (int i = startIndex + 1; i < path.size(); i++) {
            Protocol.Move m = path.get(i);
            if (m.kind != kind) break;
            if ((long) Math.floor(m.exit.y) != firstFloorY) break;
            double prevDx = prev.exit.x - prev.entry.x, prevDz = prev.exit.z - prev.entry.z;
            double curDx = m.exit.x - m.entry.x, curDz = m.exit.z - m.entry.z;
            if (Math.signum(prevDx) != Math.signum(curDx) || Math.signum(prevDz) != Math.signum(curDz)) break;
            if (m.actions != null && !m.actions.isEmpty()) break;
            end = i; prev = m;
        }
        return end;
    }
}
