package common;

/** Thrown when a received line cannot be parsed as a valid protocol message. */
public class ProtocolException extends Exception {
    private static final long serialVersionUID = 1L;

    public ProtocolException(String message) {
        super(message);
    }
}
