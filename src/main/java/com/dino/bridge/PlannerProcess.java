/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.apache.logging.log4j.LogManager
 *  org.apache.logging.log4j.Logger
 */
package com.dino.bridge;

import com.dino.bridge.BoundedUtf8LineReader;
import java.io.File;
import java.io.IOException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class PlannerProcess {
    private static final Logger LOGGER = LogManager.getLogger((String)"DinoPath");
    private static final int MAX_LOG_LINE_BYTES = 65536;
    private final File minecraftDirectory;
    private Process process;
    private long nextAttemptAt;

    public PlannerProcess(File minecraftDirectory) {
        this.minecraftDirectory = minecraftDirectory;
    }

    public synchronized boolean start(int port) {
        if (this.process != null && PlannerProcess.isAlive(this.process)) {
            return true;
        }
        this.process = null;
        long now = System.currentTimeMillis();
        if (now < this.nextAttemptAt) {
            return false;
        }
        this.nextAttemptAt = now + 5000L;
        File root = new File(this.minecraftDirectory, "dinopath-lite");
        File plannerDirectory = new File(root, "planner");
        File planner = new File(plannerDirectory, "planner.js");
        if (!planner.isFile()) {
            File directDevelopment = new File(this.minecraftDirectory, "planner");
            File parentDevelopment = new File(this.minecraftDirectory, "../planner");
            if (new File(directDevelopment, "planner.js").isFile()) {
                plannerDirectory = directDevelopment;
                planner = new File(plannerDirectory, "planner.js");
            } else if (new File(parentDevelopment, "planner.js").isFile()) {
                plannerDirectory = parentDevelopment;
                planner = new File(plannerDirectory, "planner.js");
            }
        }
        if (!planner.isFile()) {
            LOGGER.warn("Planner not found at {}; an already running localhost planner is still usable", new Object[]{new File(new File(root, "planner"), "planner.js").getAbsolutePath()});
            return false;
        }
        File bundledNode = new File(new File(new File(root, "runtime"), "win-x64"), "node.exe");
        String node = bundledNode.isFile() ? bundledNode.getAbsolutePath() : "node";
        ProcessBuilder builder = new ProcessBuilder(node, planner.getAbsolutePath(), String.valueOf(port));
        builder.directory(plannerDirectory);
        builder.redirectErrorStream(true);
        try {
            this.process = builder.start();
            this.startLogPump(this.process);
            return true;
        }
        catch (IOException error) {
            this.process = null;
            LOGGER.error("Could not start DinoPath planner with {}: {}", new Object[]{node, error.getMessage()});
            return false;
        }
    }

    public synchronized void stop() {
        if (this.process != null) {
            this.process.destroy();
            this.process = null;
        }
    }

    private void startLogPump(final Process child) {
        Thread pump = new Thread(new Runnable(){

            @Override
            public void run() {
                block3: {
                    try {
                        String line;
                        BoundedUtf8LineReader reader = new BoundedUtf8LineReader(child.getInputStream(), 65536);
                        while ((line = reader.readLine()) != null) {
                            LOGGER.info("{}", new Object[]{line});
                        }
                    }
                    catch (IOException error) {
                        if (!PlannerProcess.isAlive(child)) break block3;
                        LOGGER.warn("Planner output stream failed: {}", new Object[]{error.getMessage()});
                        child.destroy();
                    }
                }
            }
        }, "DinoPath-PlannerLog");
        pump.setDaemon(true);
        pump.start();
    }

    private static boolean isAlive(Process process) {
        try {
            process.exitValue();
            return false;
        }
        catch (IllegalThreadStateException running) {
            return true;
        }
    }
}

