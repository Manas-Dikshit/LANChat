package common;

/**
 * All message types understood by the LAN Chat protocol.
 *
 * <p>Wire format (one message per line, UTF-8):
 * {@code TYPE|field1|field2|...} where every field is escaped by
 * {@link ProtocolParser#escape(String)}.
 *
 * <pre>
 * Direction   Type          Fields
 * ----------  ------------  ---------------------------------------------------
 * C -> S      JOIN          username, protocolVersion
 * S -> C      JOIN_SUCCESS  username, welcomeText
 * S -> C      JOIN_FAILED   code, text     (USERNAME_TAKEN, INVALID_USERNAME,
 *                                           SERVER_FULL, BAD_REQUEST, VERSION)
 * C -> S      CHAT          text
 * S -> C      CHAT          sender, epochMillis, text
 * C -> S      PRIVATE       recipient, text
 * S -> C      PRIVATE       sender, recipient, epochMillis, text
 * S -> C      USER_LIST     username, username, ...
 * S -> C      USER_JOINED   username
 * S -> C      USER_LEFT     username
 * S -> C      SYSTEM        text
 * both        DISCONNECT    reason (optional)
 * S -> C      ERROR         text
 * C -> S      PING          (none)
 * S -> C      PONG          (none)
 * </pre>
 *
 * PING/PONG are a small extension used as a heartbeat so dead connections
 * (for example a Wi-Fi drop) are detected quickly.
 */
public enum MessageType {
    JOIN,
    JOIN_SUCCESS,
    JOIN_FAILED,
    CHAT,
    PRIVATE,
    USER_LIST,
    USER_JOINED,
    USER_LEFT,
    SYSTEM,
    DISCONNECT,
    ERROR,
    PING,
    PONG;

    /** Returns the matching type or {@code null} when the name is unknown. */
    public static MessageType fromName(String name) {
        try {
            return valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
