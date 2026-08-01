package com.dino.post;

import com.dino.protocol.Protocol;
import java.util.List;

public class DropDownOpt extends MovementOptimizer {
    @Override
    public int identEndOpt(int startIndex, List<Protocol.Move> path) {
        Protocol.Move first = path.get(startIndex);
        if (first.kind != Protocol.MovementKind.DROP) return startIndex;
        int end = startIndex;
        double prevExitY = first.exit.y;
        for (int i = startIndex + 1; i < path.size(); i++) {
            Protocol.Move m = path.get(i);
            if (m.kind != Protocol.MovementKind.DROP) break;
            if (m.exit.y >= prevExitY - 1e-7) break;
            if (m.actions != null && !m.actions.isEmpty()) break;
            end = i; prevExitY = m.exit.y;
        }
        return end;
    }
}
