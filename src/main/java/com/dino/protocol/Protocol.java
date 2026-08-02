/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonArray
 *  com.google.gson.JsonElement
 *  com.google.gson.JsonNull
 *  com.google.gson.JsonObject
 *  com.google.gson.JsonParser
 *  com.google.gson.JsonPrimitive
 */
package com.dino.protocol;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class Protocol {
    public static final int VERSION = 2;
    public static final long MAX_SAFE_INTEGER = 0x1FFFFFFFFFFFFFL;
    public static final int MAX_MOVES = 8192;
    public static final int MAX_ACTIONS_PER_MOVE = 16;
    public static final int MAX_ACTIONS_PER_PATH = 256;
    public static final int MAX_AVOID_EDGES = 64;
    public static final int MAX_STATE_ID = 65535;
    public static final int MIN_WORLD_COORDINATE = -30000000;
    public static final int MAX_WORLD_COORDINATE = 30000000;
    public static final int MIN_WORLD_Y = 0;
    public static final int MAX_WORLD_Y = 255;

    private Protocol() {
    }

    public static JsonObject parseObject(String line) throws ProtocolException {
        try {
            JsonElement value = new JsonParser().parse(line);
            if (!value.isJsonObject()) {
                throw new ProtocolException("Message must be a JSON object");
            }
            JsonObject object = value.getAsJsonObject();
            Protocol.requiredString(object, "type");
            return object;
        }
        catch (ProtocolException error) {
            throw error;
        }
        catch (RuntimeException error) {
            throw new ProtocolException("Invalid JSON: " + error.getMessage(), error);
        }
    }

    public static String type(JsonObject object) throws ProtocolException {
        return Protocol.requiredString(object, "type");
    }

    public static void validateReady(JsonObject object) throws ProtocolException {
        Protocol.requireType(object, "ready");
        if (Protocol.requiredInt(object, "protocol") != 2) {
            throw new ProtocolException("Planner protocol version mismatch");
        }
        if (!"1.8.9".equals(Protocol.requiredString(object, "minecraft"))) {
            throw new ProtocolException("Planner Minecraft version mismatch");
        }
    }

    public static Path decodePath(JsonObject object) throws ProtocolException {
        Protocol.requireType(object, "path");
        if (Protocol.requiredInt(object, "protocol") != 2) {
            throw new ProtocolException("Path uses unsupported protocol");
        }
        if (!"SUCCESS".equals(Protocol.requiredString(object, "status"))) {
            throw new ProtocolException("A path message must have SUCCESS status");
        }
        long requestId = Protocol.requiredSafeLong(object, "requestId");
        long epoch = Protocol.requiredSafeLong(object, "epoch");
        long revision = Protocol.requiredSafeLong(object, "worldRevision");
        long sequence = Protocol.requiredSafeLong(object, "stateSequence");
        Vec start = Protocol.requiredVec(object, "start");
        Vec goal = Protocol.requiredVec(object, "goal");
        JsonArray encodedMoves = Protocol.requiredArray(object, "moves");
        if (encodedMoves.size() == 0) {
            throw new ProtocolException("Successful path contains no moves; planner must send ARRIVED");
        }
        if (encodedMoves.size() > 8192) {
            throw new ProtocolException("Path is too large");
        }
        ArrayList<Move> moves = new ArrayList<Move>(encodedMoves.size());
        Vec previousExit = null;
        int totalActions = 0;
        for (int i = 0; i < encodedMoves.size(); ++i) {
            MovementKind kind;
            JsonElement element = encodedMoves.get(i);
            if (!element.isJsonObject()) {
                throw new ProtocolException("Move " + i + " is not an object");
            }
            JsonObject encoded = element.getAsJsonObject();
            Protocol.requireMoveFields(encoded, i);
            int index = Protocol.requiredInt(encoded, "index");
            if (index != i) {
                throw new ProtocolException("Move index discontinuity at " + i);
            }
            try {
                kind = MovementKind.valueOf(Protocol.requiredString(encoded, "kind"));
            }
            catch (IllegalArgumentException error) {
                throw new ProtocolException("Unsupported movement kind at " + i, error);
            }
            Vec entry = Protocol.requiredVec(encoded, "entry");
            Vec exit = Protocol.requiredVec(encoded, "exit");
            double cost = Protocol.requiredFiniteDouble(encoded, "cost");
            if (cost < 0.0) {
                throw new ProtocolException("Negative movement cost at " + i);
            }
            Integer side = Protocol.decodeSide(encoded, kind, i);
            List<BlockAction> actions = Protocol.decodeActions(encoded, i);
            if ((totalActions += actions.size()) > 256) {
                throw new ProtocolException("Path contains more than 256 actions");
            }
            if (previousExit != null && previousExit.distanceSquared(entry) > 1.0E-6) {
                throw new ProtocolException("Move geometry is discontinuous at " + i);
            }
            Protocol.validateGeometry(kind, entry, exit, i);
            moves.add(new Move(index, kind, entry, exit, cost, actions, side));
            previousExit = exit;
        }
        if (((Move)moves.get((int)0)).entry.distanceSquared(start) > 1.0E-6) {
            throw new ProtocolException("First move entry does not match the path start");
        }
        return new Path(requestId, epoch, revision, sequence, start, goal, moves);
    }

    private static void requireMoveFields(JsonObject encoded, int index) throws ProtocolException {
        HashSet allowed = new HashSet();
        Collections.addAll(allowed, "index", "kind", "entry", "exit", "cost", "actions", "side");
        for (Map.Entry field : encoded.entrySet()) {
            if (allowed.contains(field.getKey())) continue;
            throw new ProtocolException("Move " + index + " contains unknown field: " + (String)field.getKey());
        }
        Protocol.requiredArray(encoded, "actions");
    }

    private static Integer decodeSide(JsonObject encoded, MovementKind kind, int index) throws ProtocolException {
        if (kind == MovementKind.NEO) {
            if (!encoded.has("side")) {
                throw new ProtocolException("NEO move " + index + " is missing side");
            }
            int side = Protocol.requiredSignedInt(encoded, "side");
            if (side != -1 && side != 1) {
                throw new ProtocolException("NEO move " + index + " side must be -1 or 1");
            }
            return side;
        }
        if (encoded.has("side")) {
            throw new ProtocolException("side is forbidden for non-NEO move " + index);
        }
        return null;
    }

    private static List<BlockAction> decodeActions(JsonObject encoded, int moveIndex) throws ProtocolException {
        JsonArray values = Protocol.requiredArray(encoded, "actions");
        if (values.size() > 16) {
            throw new ProtocolException("Move " + moveIndex + " has too many actions");
        }
        ArrayList<BlockAction> actions = new ArrayList<BlockAction>(values.size());
        HashSet<String> positions = new HashSet<String>();
        for (int i = 0; i < values.size(); ++i) {
            ActionPhase phase;
            ActionKind kind;
            JsonElement value = values.get(i);
            if (!value.isJsonObject()) {
                throw new ProtocolException("Action " + i + " at move " + moveIndex + " is not an object");
            }
            JsonObject object = value.getAsJsonObject();
            Protocol.requireExactFields(object, "action " + i + " at move " + moveIndex, "kind", "phase", "pos", "expectedStateId", "resultStateId");
            try {
                kind = ActionKind.valueOf(Protocol.requiredString(object, "kind"));
                phase = ActionPhase.valueOf(Protocol.requiredString(object, "phase"));
            }
            catch (IllegalArgumentException error) {
                throw new ProtocolException("Unsupported action kind or phase at move " + moveIndex, error);
            }
            Vec pos = Protocol.requiredVec(object, "pos");
            Protocol.validateBlockPosition("action pos", pos);
            int expectedStateId = Protocol.requiredInt(object, "expectedStateId");
            int resultStateId = Protocol.requiredInt(object, "resultStateId");
            Protocol.validateStateId("expectedStateId", expectedStateId);
            Protocol.validateStateId("resultStateId", resultStateId);
            String positionKey = (int)pos.x + "," + (int)pos.y + "," + (int)pos.z;
            if (!positions.add(positionKey)) {
                throw new ProtocolException("Move " + moveIndex + " contains duplicate action position " + pos);
            }
            actions.add(new BlockAction(kind, phase, pos, expectedStateId, resultStateId));
        }
        return actions;
    }

    public static Status decodeStatus(JsonObject object) throws ProtocolException {
        Protocol.requireType(object, "status");
        if (Protocol.requiredInt(object, "protocol") != 2) {
            throw new ProtocolException("Status uses unsupported protocol");
        }
        Long requestId = Protocol.nullableSafeLong(object, "requestId");
        String status = Protocol.requiredString(object, "status");
        if (!Protocol.isKnownStatus(status)) {
            throw new ProtocolException("Unknown planner status: " + status);
        }
        String reason = Protocol.boundedText("reason", Protocol.optionalString(object, "reason", status), 64);
        String detail = Protocol.boundedText("detail", Protocol.optionalString(object, "detail", ""), 512);
        Long epoch = Protocol.optionalSafeLong(object, "epoch");
        Long revision = Protocol.optionalSafeLong(object, "worldRevision");
        return new Status(requestId, status, reason, detail, epoch, revision);
    }

    public static JsonObject hello() {
        JsonObject message = Protocol.message("hello");
        message.addProperty("protocol", (Number)2);
        message.addProperty("minecraft", "1.8.9");
        return message;
    }

    public static JsonObject worldReset(long epoch, int dimension) {
        Protocol.requireSafe("epoch", epoch);
        JsonObject message = Protocol.message("world_reset");
        message.addProperty("epoch", (Number)epoch);
        message.addProperty("revision", (Number)0L);
        message.addProperty("dimension", (Number)dimension);
        return message;
    }

    public static JsonObject chunkReplace(long epoch, long revision, int cx, int cz, JsonArray blocks) {
        JsonObject message = Protocol.worldMutation("chunk_replace", epoch, revision);
        message.addProperty("cx", (Number)cx);
        message.addProperty("cz", (Number)cz);
        message.add("blocks", (JsonElement)blocks);
        return message;
    }

    public static JsonObject blockDelta(long epoch, long revision, int x, int y, int z, int stateId) {
        JsonObject message = Protocol.worldMutation("block_delta", epoch, revision);
        message.addProperty("x", (Number)x);
        message.addProperty("y", (Number)y);
        message.addProperty("z", (Number)z);
        message.addProperty("stateId", (Number)stateId);
        return message;
    }

    public static JsonObject chunkUnload(long epoch, long revision, int cx, int cz) {
        JsonObject message = Protocol.worldMutation("chunk_unload", epoch, revision);
        message.addProperty("cx", (Number)cx);
        message.addProperty("cz", (Number)cz);
        return message;
    }

    public static JsonObject state(long epoch, long worldRevision, long sequence, Vec position, Vec velocity, float yaw, float pitch, boolean onGround, boolean inWater) {
        return Protocol.state(epoch, worldRevision, sequence, position, velocity, yaw, pitch, onGround, inWater, 20, 20.0f, 300, false, false);
    }

    public static JsonObject state(long epoch, long worldRevision, long sequence, Vec position, Vec velocity, float yaw, float pitch, boolean onGround, boolean inWater, int foodLevel, float health, int air, boolean inLava, boolean onClimbable) {
        Protocol.requireSafe("epoch", epoch);
        Protocol.requireSafe("worldRevision", worldRevision);
        Protocol.requireSafe("sequence", sequence);
        Protocol.requireFinite("yaw", yaw);
        Protocol.requireFinite("pitch", pitch);
        Protocol.requireRange("foodLevel", foodLevel, 0, 20);
        Protocol.requireFinite("health", health);
        if (health < 0.0f) {
            throw new IllegalArgumentException("health must be nonnegative");
        }
        Protocol.requireRange("air", air, 0, 300);
        JsonObject message = Protocol.message("state");
        message.addProperty("epoch", (Number)epoch);
        message.addProperty("worldRevision", (Number)worldRevision);
        message.addProperty("sequence", (Number)sequence);
        message.addProperty("x", (Number)position.x);
        message.addProperty("y", (Number)position.y);
        message.addProperty("z", (Number)position.z);
        message.addProperty("vx", (Number)velocity.x);
        message.addProperty("vy", (Number)velocity.y);
        message.addProperty("vz", (Number)velocity.z);
        message.addProperty("yaw", (Number)Float.valueOf(yaw));
        message.addProperty("pitch", (Number)Float.valueOf(pitch));
        message.addProperty("onGround", Boolean.valueOf(onGround));
        message.addProperty("inWater", Boolean.valueOf(inWater));
        message.addProperty("foodLevel", (Number)foodLevel);
        message.addProperty("health", (Number)Float.valueOf(health));
        message.addProperty("air", (Number)air);
        message.addProperty("inLava", Boolean.valueOf(inLava));
        message.addProperty("onClimbable", Boolean.valueOf(onClimbable));
        return message;
    }

    public static JsonObject goTo(long requestId, long epoch, long revision, long stateSequence, Vec goal) {
        return Protocol.goTo(requestId, epoch, revision, stateSequence, goal, Options.DEFAULT, Collections.emptyList());
    }

    public static JsonObject goTo(long requestId, long epoch, long revision, long stateSequence, Vec goal, Options options, List<AvoidEdge> avoid) {
        Protocol.requireSafe("requestId", requestId);
        Protocol.requireSafe("epoch", epoch);
        Protocol.requireSafe("worldRevision", revision);
        Protocol.requireSafe("stateSequence", stateSequence);
        Protocol.requireGoal(goal);
        if (options == null) {
            throw new IllegalArgumentException("options are required");
        }
        if (avoid == null || avoid.size() > 64) {
            throw new IllegalArgumentException("avoid must contain at most 64 edges");
        }
        JsonObject message = Protocol.message("goto");
        message.addProperty("requestId", (Number)requestId);
        message.addProperty("epoch", (Number)epoch);
        message.addProperty("worldRevision", (Number)revision);
        message.addProperty("stateSequence", (Number)stateSequence);
        message.add("goal", (JsonElement)goal.toJson());
        message.add("options", (JsonElement)options.toJson());
        JsonArray encodedAvoid = new JsonArray();
        HashSet<String> seen = new HashSet<String>();
        for (AvoidEdge edge : avoid) {
            if (edge == null) {
                throw new IllegalArgumentException("avoid edges may not be null");
            }
            String key = edge.kind.name() + ":" + edge.entry + ":" + edge.exit + ":" + edge.side;
            if (!seen.add(key)) {
                throw new IllegalArgumentException("avoid contains a duplicate edge");
            }
            encodedAvoid.add((JsonElement)edge.toJson());
        }
        message.add("avoid", (JsonElement)encodedAvoid);
        return message;
    }

    private static void requireGoal(Vec goal) {
        if (goal == null || goal.x != Math.rint(goal.x) || goal.y != Math.rint(goal.y) || goal.z != Math.rint(goal.z) || goal.x < -3.0E7 || goal.x > 3.0E7 || goal.z < -3.0E7 || goal.z > 3.0E7 || goal.y < 0.0 || goal.y > 255.0) {
            throw new IllegalArgumentException("goal must be an integer Minecraft coordinate within world bounds");
        }
    }

    public static JsonObject cancel(long requestId) {
        Protocol.requireSafe("requestId", requestId);
        JsonObject message = Protocol.message("cancel");
        message.addProperty("requestId", (Number)requestId);
        return message;
    }

    private static JsonObject message(String type) {
        JsonObject message = new JsonObject();
        message.addProperty("type", type);
        return message;
    }

    private static JsonObject worldMutation(String type, long epoch, long revision) {
        Protocol.requireSafe("epoch", epoch);
        Protocol.requireSafe("revision", revision);
        JsonObject message = Protocol.message(type);
        message.addProperty("epoch", (Number)epoch);
        message.addProperty("revision", (Number)revision);
        return message;
    }

    private static void validateGeometry(MovementKind kind, Vec entry, Vec exit, int index) throws ProtocolException {
        double dx = Math.abs(exit.x - entry.x);
        double dy = exit.y - entry.y;
        double dz = Math.abs(exit.z - entry.z);
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        int blockDx = Math.abs(Protocol.floor(exit.x) - Protocol.floor(entry.x));
        int blockDz = Math.abs(Protocol.floor(exit.z) - Protocol.floor(entry.z));
        // The string-pull optimizer merges consecutive WALK/DIAGONAL_WALK/ASCEND/DROP
        // nodes into one long straight segment, so those kinds can span the entire
        // path length. Precise-launch kinds keep the strict 12.0 plausibility ceiling.
        boolean mergeable = kind == MovementKind.WALK
            || kind == MovementKind.DIAGONAL_WALK
            || kind == MovementKind.ASCEND
            || kind == MovementKind.DROP;
        if ((!mergeable && horizontal > 12.0) || Math.abs(dy) > 64.0) {
            throw new ProtocolException("Implausible move geometry at " + index);
        }
        switch (kind) {
            case WALK: {
                // Merged WALK segments span many flat-per-step nodes, so on a
                // staircase the net vertical (dy) can far exceed the original
                // per-node 0.6 limit. Allow any slope up to 45 degrees
                // (|dy| <= horizontal); the global 64.0 dy ceiling guards the
                // absurd case. horizontal >= 0.01 rules out a zero-length move.
                if (horizontal >= 0.01 && Math.abs(dy) <= horizontal) break;
                throw new ProtocolException("Invalid WALK geometry at " + index);
            }
            case DIAGONAL_WALK: {
                // A merged DIAGONAL_WALK segment keeps the first node's kind but
                // can net to a single axis (e.g. a NE/SE zigzag nets purely
                // north). So don't require both axes to move; just require a
                // valid non-zero move up to a 45-degree slope.
                if (horizontal >= 0.01 && Math.abs(dy) <= horizontal) break;
                throw new ProtocolException("Invalid DIAGONAL_WALK geometry at " + index);
            }
            case ASCEND: {
                // ASCEND is not merged by string-pull (simWalkSegment is too
                // permissive for vertical climbs), so keep the original
                // single-step-up constraint: dy in [0.5, 1.5].
                if (dy >= 0.5 && dy <= 1.5 && horizontal >= 0.01) break;
                throw new ProtocolException("Invalid ASCEND geometry at " + index);
            }
            case DROP: {
                // Merged drops chain falls into one segment; keep the downward
                // constraint (dy in (-24, 0)). Horizontal is bounded globally.
                if (dy < 0.0 && dy > -24.0) break;
                throw new ProtocolException("Invalid DROP geometry at " + index);
            }
            case GAP_JUMP: {
                int gapDistance = Protocol.cardinalDistance(blockDx, blockDz);
                if (gapDistance >= 2 && gapDistance <= 5 && !(dy > 1.5) && !(dy < -1.5)) break;
                throw new ProtocolException("Invalid GAP_JUMP geometry at " + index);
            }
            case PARKOUR_DIAGONAL: {
                if (!(blockDx == 0 || blockDz == 0 || horizontal < 1.0 || horizontal > 5.75 || dy > 1.5) && !(dy < -1.5)) break;
                throw new ProtocolException("Invalid PARKOUR_DIAGONAL geometry at " + index);
            }
            case NEO: {
                int neoDistance = Protocol.cardinalDistance(blockDx, blockDz);
                if ((neoDistance == 2 || neoDistance == 3) && !(Math.abs(dy) > 1.0E-6)) break;
                throw new ProtocolException("Invalid NEO geometry at " + index);
            }
            case SWIM: {
                double threeDimensional = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (!(threeDimensional < 0.01) && !(threeDimensional > Math.sqrt(3.0) + 1.0E-4) && !(Math.abs(dy) > 1.0001)) break;
                throw new ProtocolException("Invalid SWIM geometry at " + index);
            }
            case CLIMB: {
                if (blockDx == 0 && blockDz == 0 && !(Math.abs(dy) < 0.9999) && !(Math.abs(dy) > 8.0001)) break;
                throw new ProtocolException("Invalid CLIMB geometry at " + index);
            }
            case STRAIGHT_DOWN: {
                if (blockDx == 0 && blockDz == 0 && !(Math.abs(dy + 1.0) > 1.0E-6)) break;
                throw new ProtocolException("Invalid STRAIGHT_DOWN geometry at " + index);
            }
            case BRIDGE: {
                if (Protocol.cardinalDistance(blockDx, blockDz) == 1 && !(Math.abs(dy) > 1.0E-6)) break;
                throw new ProtocolException("Invalid BRIDGE geometry at " + index);
            }
            case TOWER: {
                if (blockDx == 0 && blockDz == 0 && !(Math.abs(dy - 1.0) > 1.0E-6)) break;
                throw new ProtocolException("Invalid TOWER geometry at " + index);
            }
            default: {
                throw new ProtocolException("Unhandled movement kind");
            }
        }
    }

    private static int cardinalDistance(int dx, int dz) {
        if (dx == 0 == (dz == 0)) {
            return -1;
        }
        return dx + dz;
    }

    private static boolean isKnownStatus(String value) {
        return "ARRIVED".equals(value) || "NO_PATH".equals(value) || "CANCELED".equals(value) || "TIMEOUT".equals(value) || "LIMIT".equals(value) || "STALE_WORLD".equals(value) || "STALE_STATE".equals(value) || "INVALID_REQUEST".equals(value) || "PROTOCOL_ERROR".equals(value) || "ERROR".equals(value);
    }

    private static void requireType(JsonObject object, String expected) throws ProtocolException {
        String actual = Protocol.requiredString(object, "type");
        if (!expected.equals(actual)) {
            throw new ProtocolException("Expected " + expected + ", received " + actual);
        }
    }

    private static JsonArray requiredArray(JsonObject object, String name) throws ProtocolException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonArray()) {
            throw new ProtocolException("Missing array field: " + name);
        }
        return element.getAsJsonArray();
    }

    private static void requireExactFields(JsonObject object, String context, String ... expected) throws ProtocolException {
        HashSet fields = new HashSet();
        Collections.addAll(fields, expected);
        for (Map.Entry entry : object.entrySet()) {
            if (fields.contains(entry.getKey())) continue;
            throw new ProtocolException(context + " contains unknown field: " + (String)entry.getKey());
        }
        for (String field : expected) {
            if (object.has(field)) continue;
            throw new ProtocolException(context + " is missing field: " + field);
        }
    }

    private static Vec requiredVec(JsonObject object, String name) throws ProtocolException {
        JsonArray value = Protocol.requiredArray(object, name);
        if (value.size() != 3) {
            throw new ProtocolException(name + " must have exactly three components");
        }
        return new Vec(Protocol.finiteElement(value.get(0), name), Protocol.finiteElement(value.get(1), name), Protocol.finiteElement(value.get(2), name));
    }

    private static double finiteElement(JsonElement element, String field) throws ProtocolException {
        try {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
                throw new ProtocolException(field + " contains a non-number");
            }
            double value = element.getAsDouble();
            Protocol.requireFinite(field, value);
            return value;
        }
        catch (ProtocolException error) {
            throw error;
        }
        catch (RuntimeException error) {
            throw new ProtocolException("Invalid number in " + field, error);
        }
    }

    private static String requiredString(JsonObject object, String name) throws ProtocolException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new ProtocolException("Missing string field: " + name);
        }
        return element.getAsString();
    }

    private static String optionalString(JsonObject object, String name, String fallback) throws ProtocolException {
        if (!object.has(name)) {
            return fallback;
        }
        return Protocol.requiredString(object, name);
    }

    private static String boundedText(String name, String value, int maximum) throws ProtocolException {
        if (value.length() > maximum) {
            throw new ProtocolException(name + " exceeds " + maximum + " characters");
        }
        return value;
    }

    private static int requiredInt(JsonObject object, String name) throws ProtocolException {
        long value = Protocol.requiredSafeLong(object, name);
        if (value > Integer.MAX_VALUE) {
            throw new ProtocolException(name + " exceeds integer range");
        }
        return (int)value;
    }

    private static int requiredSignedInt(JsonObject object, String name) throws ProtocolException {
        JsonElement element = object.get(name);
        if (element == null) {
            throw new ProtocolException("Missing integer field: " + name);
        }
        try {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
                throw new ProtocolException(name + " is not a number");
            }
            return new BigDecimal(element.getAsString()).intValueExact();
        }
        catch (ProtocolException error) {
            throw error;
        }
        catch (RuntimeException error) {
            throw new ProtocolException(name + " is not an integer", error);
        }
    }

    private static double requiredFiniteDouble(JsonObject object, String name) throws ProtocolException {
        JsonElement element = object.get(name);
        if (element == null) {
            throw new ProtocolException("Missing number field: " + name);
        }
        return Protocol.finiteElement(element, name);
    }

    private static long requiredSafeLong(JsonObject object, String name) throws ProtocolException {
        JsonElement element = object.get(name);
        if (element == null) {
            throw new ProtocolException("Missing integer field: " + name);
        }
        return Protocol.safeLong(element, name);
    }

    private static Long nullableSafeLong(JsonObject object, String name) throws ProtocolException {
        JsonElement element = object.get(name);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        return Protocol.safeLong(element, name);
    }

    private static Long optionalSafeLong(JsonObject object, String name) throws ProtocolException {
        if (!object.has(name)) {
            return null;
        }
        return Protocol.nullableSafeLong(object, name);
    }

    private static long safeLong(JsonElement element, String name) throws ProtocolException {
        try {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
                throw new ProtocolException(name + " is not a number");
            }
            BigDecimal decimal = new BigDecimal(element.getAsString());
            long value = decimal.longValueExact();
            Protocol.requireSafe(name, value);
            return value;
        }
        catch (ProtocolException error) {
            throw error;
        }
        catch (RuntimeException error) {
            throw new ProtocolException(name + " is not a safe integer", error);
        }
    }

    private static boolean optionalTrue(JsonObject object, String name) throws ProtocolException {
        if (!object.has(name)) {
            return false;
        }
        JsonElement element = object.get(name);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw new ProtocolException(name + " must be boolean");
        }
        return element.getAsBoolean();
    }

    private static void validateBlockPosition(String name, Vec position) throws ProtocolException {
        if (!Protocol.isBlockPosition(position)) {
            throw new ProtocolException(name + " must be an integer block coordinate within world bounds");
        }
    }

    private static void requireBlockPosition(String name, Vec position) {
        if (!Protocol.isBlockPosition(position)) {
            throw new IllegalArgumentException(name + " must be an integer block coordinate within world bounds");
        }
    }

    private static boolean isBlockPosition(Vec position) {
        return position != null && position.x == Math.rint(position.x) && position.y == Math.rint(position.y) && position.z == Math.rint(position.z) && position.x >= -3.0E7 && position.x <= 3.0E7 && position.z >= -3.0E7 && position.z <= 3.0E7 && position.y >= 0.0 && position.y <= 255.0;
    }

    private static void requireAvoidEndpoint(String name, Vec endpoint) {
        boolean quantizedY;
        int blockX = Protocol.floor(endpoint.x);
        int blockZ = Protocol.floor(endpoint.z);
        boolean centered = Math.abs(endpoint.x - ((double)blockX + 0.5)) <= 1.0E-7 && Math.abs(endpoint.z - ((double)blockZ + 0.5)) <= 1.0E-7;
        boolean bl = quantizedY = Math.abs(endpoint.y * 16.0 - Math.rint(endpoint.y * 16.0)) <= 1.0E-7;
        if (!centered || !quantizedY || blockX < -30000000 || blockX > 30000000 || blockZ < -30000000 || blockZ > 30000000 || endpoint.y < 0.0 || endpoint.y > 255.0) {
            throw new IllegalArgumentException(name + " must use centered X/Z and sixteenth-quantized Y");
        }
    }

    private static void requireSide(MovementKind kind, Integer side) {
        if (kind == MovementKind.NEO) {
            if (side == null || side != -1 && side != 1) {
                throw new IllegalArgumentException("NEO side must be -1 or 1");
            }
        } else if (side != null) {
            throw new IllegalArgumentException("side is only valid for NEO edges");
        }
    }

    private static void validateStateId(String name, int stateId) throws ProtocolException {
        if (stateId < 0 || stateId > 65535) {
            throw new ProtocolException(name + " must be from 0 through " + 65535);
        }
    }

    private static void requireStateId(String name, int stateId) {
        Protocol.requireRange(name, stateId, 0, 65535);
    }

    private static void requireRange(String name, int value, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be from " + minimum + " through " + maximum);
        }
    }

    private static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }

    private static void requireSafe(String name, long value) {
        if (value < 0L || value > 0x1FFFFFFFFFFFFFL) {
            throw new IllegalArgumentException(name + " must be a nonnegative JSON-safe integer");
        }
    }

    private static void requireFinite(String name, double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }

    public static final class ProtocolException
    extends Exception {
        public ProtocolException(String message) {
            super(message);
        }

        public ProtocolException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static final class Status {
        public final Long requestId;
        public final String status;
        public final String reason;
        public final String detail;
        public final Long epoch;
        public final Long worldRevision;

        private Status(Long requestId, String status, String reason, String detail, Long epoch, Long worldRevision) {
            this.requestId = requestId;
            this.status = status;
            this.reason = reason;
            this.detail = detail;
            this.epoch = epoch;
            this.worldRevision = worldRevision;
        }
    }

    public static final class Path {
        public final long requestId;
        public final long epoch;
        public final long worldRevision;
        public final long stateSequence;
        public final Vec start;
        public final Vec goal;
        public final List<Move> moves;

        private Path(long requestId, long epoch, long worldRevision, long stateSequence, Vec start, Vec goal, List<Move> moves) {
            this.requestId = requestId;
            this.epoch = epoch;
            this.worldRevision = worldRevision;
            this.stateSequence = stateSequence;
            this.start = start;
            this.goal = goal;
            this.moves = Collections.unmodifiableList(new ArrayList<Move>(moves));
        }

        /** Public factory for post-optimizers. */
        public static Path create(long requestId, long epoch, long worldRevision,
                                   long stateSequence, Vec start, Vec goal,
                                   List<Move> moves) {
            return new Path(requestId, epoch, worldRevision, stateSequence, start, goal, moves);
        }

        public boolean requires(MovementKind kind) {
            for (Move move : this.moves) {
                if (move.kind != kind) continue;
                return true;
            }
            return false;
        }

        public boolean requires(ActionKind kind) {
            for (Move move : this.moves) {
                for (BlockAction action : move.actions) {
                    if (action.kind != kind) continue;
                    return true;
                }
            }
            return false;
        }

        public int actionCount() {
            int count = 0;
            for (Move move : this.moves) {
                count += move.actions.size();
            }
            return count;
        }
    }

    public static final class AvoidEdge {
        public final MovementKind kind;
        public final Vec entry;
        public final Vec exit;
        public final Integer side;

        public AvoidEdge(MovementKind kind, Vec entry, Vec exit, Integer side) {
            if (kind == null || entry == null || exit == null) {
                throw new IllegalArgumentException("avoid edge kind and endpoints are required");
            }
            Protocol.requireAvoidEndpoint("avoid entry", entry);
            Protocol.requireAvoidEndpoint("avoid exit", exit);
            Protocol.requireSide(kind, side);
            this.kind = kind;
            this.entry = entry;
            this.exit = exit;
            this.side = side;
        }

        public AvoidEdge(Move move) {
            this(move.kind, move.entry, move.exit, move.side);
        }

        private JsonObject toJson() {
            JsonObject object = new JsonObject();
            object.addProperty("kind", this.kind.name());
            object.add("entry", (JsonElement)this.entry.toJson());
            object.add("exit", (JsonElement)this.exit.toJson());
            if (this.side == null) {
                object.add("side", (JsonElement)JsonNull.INSTANCE);
            } else {
                object.addProperty("side", (Number)this.side);
            }
            return object;
        }
    }

    public static final class Options {
        public static final Options DEFAULT = new Options(true, true, true, true, false, false, false, false, false, 0, 0);
        public final boolean allowParkour;
        public final boolean allowNeo;
        public final boolean allowSwim;
        public final boolean allowClimb;
        public final boolean allowBreak;
        public final boolean allowPlace;
        public final boolean allowBridge;
        public final boolean allowTower;
        public final boolean allowSprintJump;
        public final int scaffoldCount;
        public final int scaffoldStateId;

        public Options(boolean allowParkour, boolean allowNeo, boolean allowSwim, boolean allowClimb, boolean allowBreak, boolean allowPlace, boolean allowBridge, boolean allowTower, boolean allowSprintJump, int scaffoldCount, int scaffoldStateId) {
            if (scaffoldCount < 0) {
                throw new IllegalArgumentException("scaffoldCount must be nonnegative");
            }
            Protocol.requireStateId("scaffoldStateId", scaffoldStateId);
            this.allowParkour = allowParkour;
            this.allowNeo = allowNeo;
            this.allowSwim = allowSwim;
            this.allowClimb = allowClimb;
            this.allowBreak = allowBreak;
            this.allowPlace = allowPlace;
            this.allowBridge = allowBridge;
            this.allowTower = allowTower;
            this.allowSprintJump = allowSprintJump;
            this.scaffoldCount = scaffoldCount;
            this.scaffoldStateId = scaffoldStateId;
        }

        private JsonObject toJson() {
            JsonObject object = new JsonObject();
            object.addProperty("allowParkour", Boolean.valueOf(this.allowParkour));
            object.addProperty("allowNeo", Boolean.valueOf(this.allowNeo));
            object.addProperty("allowSwim", Boolean.valueOf(this.allowSwim));
            object.addProperty("allowClimb", Boolean.valueOf(this.allowClimb));
            object.addProperty("allowBreak", Boolean.valueOf(this.allowBreak));
            object.addProperty("allowPlace", Boolean.valueOf(this.allowPlace));
            object.addProperty("allowBridge", Boolean.valueOf(this.allowBridge));
            object.addProperty("allowTower", Boolean.valueOf(this.allowTower));
            object.addProperty("allowSprintJump", Boolean.valueOf(this.allowSprintJump));
            object.addProperty("scaffoldCount", (Number)this.scaffoldCount);
            object.addProperty("scaffoldStateId", (Number)this.scaffoldStateId);
            return object;
        }
    }

    public static final class BlockAction {
        public final ActionKind kind;
        public final ActionPhase phase;
        public final Vec pos;
        public final int expectedStateId;
        public final int resultStateId;

        public BlockAction(ActionKind kind, ActionPhase phase, Vec pos, int expectedStateId, int resultStateId) {
            if (kind == null || phase == null) {
                throw new IllegalArgumentException("action kind and phase are required");
            }
            Protocol.requireBlockPosition("action pos", pos);
            Protocol.requireStateId("expectedStateId", expectedStateId);
            Protocol.requireStateId("resultStateId", resultStateId);
            this.kind = kind;
            this.phase = phase;
            this.pos = pos;
            this.expectedStateId = expectedStateId;
            this.resultStateId = resultStateId;
        }
    }

    public static final class Move {
        public final int index;
        public final MovementKind kind;
        public final Vec entry;
        public final Vec exit;
        public final double cost;
        public final List<BlockAction> actions;
        public final Integer side;

        private Move(int index, MovementKind kind, Vec entry, Vec exit, double cost, List<BlockAction> actions, Integer side) {
            this.index = index;
            this.kind = kind;
            this.entry = entry;
            this.exit = exit;
            this.cost = cost;
            this.actions = Collections.unmodifiableList(new ArrayList<BlockAction>(actions));
            this.side = side;
        }

        /** Public factory for post-optimizers to create merged moves. */
        public static Move create(MovementKind kind, Vec entry, Vec exit,
                                   double cost, List<BlockAction> actions, Integer side) {
            return new Move(-1, kind, entry, exit, cost,
                actions != null ? actions : Collections.<BlockAction>emptyList(), side);
        }
    }

    public static final class Vec {
        public final double x;
        public final double y;
        public final double z;

        public Vec(double x, double y, double z) {
            Protocol.requireFinite("x", x);
            Protocol.requireFinite("y", y);
            Protocol.requireFinite("z", z);
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public double distanceSquared(Vec other) {
            double dx = this.x - other.x;
            double dy = this.y - other.y;
            double dz = this.z - other.z;
            return dx * dx + dy * dy + dz * dz;
        }

        public double horizontalDistanceSquared(Vec other) {
            double dx = this.x - other.x;
            double dz = this.z - other.z;
            return dx * dx + dz * dz;
        }

        public JsonArray toJson() {
            JsonArray array = new JsonArray();
            array.add((JsonElement)new JsonPrimitive((Number)this.x));
            array.add((JsonElement)new JsonPrimitive((Number)this.y));
            array.add((JsonElement)new JsonPrimitive((Number)this.z));
            return array;
        }

        public String toString() {
            return "[" + this.x + ", " + this.y + ", " + this.z + "]";
        }
    }

    public static enum ActionPhase {
        BEFORE,
        DURING;

    }

    public static enum ActionKind {
        BREAK,
        PLACE;

    }

    public static enum MovementKind {
        WALK,
        DIAGONAL_WALK,
        ASCEND,
        DROP,
        GAP_JUMP,
        PARKOUR_DIAGONAL,
        NEO,
        SWIM,
        CLIMB,
        STRAIGHT_DOWN,
        BRIDGE,
        TOWER;

    }
}

