/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonObject
 */
package com.dino.bridge;

import com.google.gson.JsonObject;
import com.dino.bridge.BoundedUtf8LineReader;
import com.dino.protocol.Protocol;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PlannerBridge {
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final int MAX_QUEUED_MESSAGES = 2048;
    private static final int MAX_LINE_BYTES = 0x1000000;
    private final String host;
    private final int port;
    private final BlockingQueue<JsonObject> outbound = new ArrayBlockingQueue<JsonObject>(2048);
    private final BlockingQueue<RawEvent> inbound = new ArrayBlockingQueue<RawEvent>(2048);
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean connected;
    private volatile Socket activeSocket;
    private Thread ioThread;

    public PlannerBridge(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public synchronized void start() {
        if (this.ioThread != null) {
            return;
        }
        this.ioThread = new Thread(new Runnable(){

            @Override
            public void run() {
                PlannerBridge.this.runLoop();
            }
        }, "DinoPath-PlannerBridge");
        this.ioThread.setDaemon(true);
        this.ioThread.start();
    }

    public boolean isConnected() {
        return this.connected;
    }

    public boolean send(JsonObject message) {
        if (!this.connected || this.closed.get()) {
            return false;
        }
        if (!this.outbound.offer(message)) {
            this.reconnectAfterOverflow();
            return false;
        }
        return true;
    }

    public List<Event> drainEvents(int limit) {
        RawEvent raw;
        ArrayList<Event> result = new ArrayList<Event>();
        for (int i = 0; i < limit && (raw = (RawEvent)this.inbound.poll()) != null; ++i) {
            if (raw.type != EventType.MESSAGE) {
                result.add(Event.simple(raw.type, raw.data));
                continue;
            }
            try {
                result.add(Event.message(Protocol.parseObject(raw.data)));
                continue;
            }
            catch (Protocol.ProtocolException error) {
                result.add(Event.simple(EventType.MALFORMED, error.getMessage()));
            }
        }
        return result;
    }

    private void reconnectAfterOverflow() {
        Socket socket = this.activeSocket;
        if (socket != null) {
            try {
                socket.close();
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
    }

    public synchronized void close() {
        if (!this.closed.compareAndSet(false, true)) {
            return;
        }
        this.connected = false;
        this.outbound.clear();
        Socket socket = this.activeSocket;
        if (socket != null) {
            try {
                socket.close();
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
        if (this.ioThread != null) {
            this.ioThread.interrupt();
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private void runLoop() {
        while (!this.closed.get()) {
            Socket socket = null;
            String disconnectReason = "connection closed";
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(this.host, this.port), 750);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(100);
                this.activeSocket = socket;
                this.outbound.clear();
                this.connected = true;
                this.offerInbound(new RawEvent(EventType.CONNECTED, ""));
                this.runSession(socket);
            }
            catch (IOException error) {
                disconnectReason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            }
            finally {
                boolean wasConnected = this.connected;
                this.connected = false;
                this.outbound.clear();
                this.activeSocket = null;
                if (socket != null) {
                    try {
                        socket.close();
                    }
                    catch (IOException iOException) {}
                }
                if (wasConnected) {
                    this.offerInbound(new RawEvent(EventType.DISCONNECTED, disconnectReason));
                }
            }
            if (this.closed.get()) continue;
            try {
                Thread.sleep(750L);
            }
            catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void runSession(Socket socket) throws IOException {
        BoundedUtf8LineReader reader = new BoundedUtf8LineReader(socket.getInputStream(), 0x1000000);
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), UTF_8));
        while (!this.closed.get() && !socket.isClosed()) {
            JsonObject message;
            boolean wrote = false;
            while ((message = (JsonObject)this.outbound.poll()) != null) {
                writer.write(message.toString());
                writer.write(10);
                wrote = true;
            }
            if (wrote) {
                writer.flush();
            }
            try {
                String received = reader.readLine();
                if (received == null) {
                    throw new IOException("planner closed the connection");
                }
                if (received.trim().isEmpty()) continue;
                this.offerInbound(new RawEvent(EventType.MESSAGE, received));
            }
            catch (SocketTimeoutException socketTimeoutException) {}
        }
    }

    private void offerInbound(RawEvent event) {
        if (!this.inbound.offer(event)) {
            this.inbound.poll();
            this.inbound.offer(new RawEvent(EventType.MALFORMED, "planner event queue overflow"));
        }
    }

    private static final class RawEvent {
        final EventType type;
        final String data;

        RawEvent(EventType type, String data) {
            this.type = type;
            this.data = data;
        }
    }

    public static final class Event {
        public final EventType type;
        public final JsonObject message;
        public final String detail;

        private Event(EventType type, JsonObject message, String detail) {
            this.type = type;
            this.message = message;
            this.detail = detail;
        }

        static Event simple(EventType type, String detail) {
            return new Event(type, null, detail);
        }

        static Event message(JsonObject message) {
            return new Event(EventType.MESSAGE, message, "");
        }
    }

    public static enum EventType {
        CONNECTED,
        DISCONNECTED,
        MESSAGE,
        MALFORMED;

    }
}

