package com.exkor.orion.session;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Client restarts for an expired login, kept on disk because each restart starts a new process.
 * At most {@link #MAX} per hour, so a login that can't be refreshed doesn't loop forever.
 */
final class LoginRestarts {
    static final int MAX = 3;
    private static final long WINDOW_MS = 60 * 60_000L;

    private LoginRestarts() {}

    /** Records a restart at {@code now} and returns true, or false if there were already {@link #MAX} this hour. */
    static boolean allow(Path file, long now) {
        List<Long> recent = new ArrayList<>();
        try {
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    try {
                        long t = Long.parseLong(line.trim());
                        if (now - t < WINDOW_MS) {
                            recent.add(t);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            if (recent.size() >= MAX) {
                return false;
            }
            recent.add(now);
            Files.createDirectories(file.getParent());
            Files.write(file, recent.stream().map(String::valueOf).toList(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return recent.size() < MAX;
        }
        return true;
    }
}
