package model;

/** Immutable snapshot of a connected user, used by the server dashboard. */
public record User(String username, String remoteAddress, long connectedAt, int messagesSent) {
}
