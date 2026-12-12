package client;

/** Lifecycle of the client's connection to the server. */
public enum ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING
}
