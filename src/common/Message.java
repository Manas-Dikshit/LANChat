package common;

import java.util.ArrayList;
import java.util.List;

/**
 * An immutable protocol message: a type plus an ordered list of text fields.
 * Accessing a field that does not exist returns an empty string, so handlers
 * never fail with an exception on short or malformed messages.
 */
public record Message(MessageType type, List<String> fields) {

    public Message {
        fields = List.copyOf(fields);
    }

    public static Message of(MessageType type, String... fields) {
        List<String> list = new ArrayList<>(fields.length);
        for (String f : fields) {
            list.add(f == null ? "" : f);
        }
        return new Message(type, list);
    }

    public static Message ofList(MessageType type, List<String> fields) {
        return new Message(type, fields);
    }

    /** Returns field {@code index}, or "" if there is no such field. */
    public String field(int index) {
        return index >= 0 && index < fields.size() ? fields.get(index) : "";
    }

    public int fieldCount() {
        return fields.size();
    }
}
