package com.dino.post;

import com.dino.exec.MovementSimulator;
import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import java.util.ArrayList;
import java.util.List;

/**
 * Physics-sim-based string-pull optimizer. Runs AFTER the geometric
 * optimizer. For each WALK/DIAGONAL_WALK/DROP move, binary-searches
 * for the farthest reachable node using MovementSimulator.simWalkSegment().
 * Merges the range into one long straight segment.
 */
public class SimStringPullOpt {

    private final MovementSimulator simulator;

    public SimStringPullOpt(MovementSimulator simulator) {
        this.simulator = simulator;
    }

    public List<Protocol.Move> simplify(List<Protocol.Move> moves,
                                         WorldClient world,
                                         EntityPlayerSP player) {
        if (moves == null || moves.size() <= 1 || world == null || player == null) {
            return moves;
        }
        List<Protocol.Move> result = new ArrayList<>();
        int i = 0;
        while (i < moves.size()) {
            Protocol.Move current = moves.get(i);
            if (!isSimplifiableKind(current.kind)) {
                result.add(current);
                i++;
                continue;
            }
            int farthest = binarySearchFarthest(moves, i, world, player);
            if (farthest > i) {
                result.add(mergeSegment(moves, i, farthest));
                i = farthest + 1;
            } else {
                result.add(current);
                i++;
            }
        }
        return result;
    }

    private int binarySearchFarthest(List<Protocol.Move> moves, int startIdx,
                                      WorldClient world, EntityPlayerSP player) {
        int lo = startIdx + 1;
        int hi = findMaxMergeable(moves, startIdx);
        int best = startIdx;

        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (!isMergeableRange(moves, startIdx, mid)) {
                hi = mid - 1;
                continue;
            }
            Protocol.Move target = moves.get(mid);
            if (simulator.simWalkSegment(world, player,
                    target.exit.x, target.exit.y, target.exit.z)) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best;
    }

    private int findMaxMergeable(List<Protocol.Move> moves, int startIdx) {
        int end = startIdx;
        for (int i = startIdx + 1; i < moves.size(); i++) {
            Protocol.Move m = moves.get(i);
            if (!isSimplifiableKind(m.kind)) break;
            if (m.actions != null && !m.actions.isEmpty()) break;
            end = i;
        }
        return end;
    }

    private boolean isMergeableRange(List<Protocol.Move> moves, int startIdx, int endIdx) {
        for (int i = startIdx; i <= endIdx; i++) {
            Protocol.Move m = moves.get(i);
            if (!isSimplifiableKind(m.kind)) return false;
            if (m.actions != null && !m.actions.isEmpty()) return false;
        }
        return true;
    }

    private boolean isSimplifiableKind(Protocol.MovementKind kind) {
        return kind == Protocol.MovementKind.WALK
            || kind == Protocol.MovementKind.DIAGONAL_WALK
            || kind == Protocol.MovementKind.DROP;
    }

    private Protocol.Move mergeSegment(List<Protocol.Move> moves, int startIdx, int endIdx) {
        Protocol.Move first = moves.get(startIdx);
        Protocol.Move last = moves.get(endIdx);
        double summedCost = 0;
        List<Protocol.BlockAction> allActions = new ArrayList<>();
        for (int i = startIdx + 1; i <= endIdx; i++) {
            Protocol.Move m = moves.get(i);
            summedCost += m.cost;
            if (m.actions != null) allActions.addAll(m.actions);
        }
        if (first.actions != null) allActions.addAll(first.actions);
        if (allActions.isEmpty()) allActions = null;
        // Choose the merged kind by the OVERALL slope, not the first node's kind.
        // Matches the brain's stringPull mergeSegment logic: a shallow descent is
        // walkable (WALK/DIAGONAL_WALK) so the bot sprint-jumps down it; a steep
        // descent is a real drop (DROP) for the live-steering executor.
        double horiz = Math.sqrt(
            (last.exit.x - first.entry.x) * (last.exit.x - first.entry.x)
            + (last.exit.z - first.entry.z) * (last.exit.z - first.entry.z));
        double vert = last.exit.y - first.entry.y;
        Protocol.MovementKind kind = first.kind;
        if (vert < -0.6 && Math.abs(vert) > horiz) {
            kind = Protocol.MovementKind.DROP;
        } else if (vert >= -0.6) {
            double dx = Math.abs(last.exit.x - first.entry.x);
            double dz = Math.abs(last.exit.z - first.entry.z);
            kind = (dx > 0.1 && dz > 0.1) ? Protocol.MovementKind.DIAGONAL_WALK
                                          : Protocol.MovementKind.WALK;
        }
        return Protocol.Move.create(kind,
            new Protocol.Vec(first.entry.x, first.entry.y, first.entry.z),
            new Protocol.Vec(last.exit.x, last.exit.y, last.exit.z),
            summedCost, allActions, first.side);
    }
}
