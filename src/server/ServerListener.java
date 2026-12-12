package server;

/**
 * Callbacks from the server to an observer (the dashboard or a console).
 * Methods are invoked on server threads, never on the Swing thread.
 */
public interface ServerListener {

    /** A new log line (already timestamped). */
    default void onLog(String line) {
    }

    /** The set of connected users changed. */
    default void onUsersChanged() {
    }

    /** The server started or stopped. */
    default void onRunningChanged(boolean running) {
    }
}
