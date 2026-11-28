package com.exkor.orion.flip;

/** Where flips come from. Flips are handed to the consumer given at construction, on the source's own thread. */
public interface FlipSource {
    record Status(String name, boolean connected, boolean loggedIn, String loginLink, String lastMessage) {}

    void start(String username);

    void stop();

    /** The rules changed: send the source's own filters again. */
    default void reconfigure() {}

    /** The game is closing: release everything, synchronously. */
    default void shutdown() {
        stop();
    }

    boolean connected();

    Status status();

    /** The sidebar lines, so the source knows purse and location. */
    default void updateScoreboard(java.util.List<String> lines) {}
}
