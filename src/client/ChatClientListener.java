package client;

import model.ChatMessage;

import java.util.List;

/**
 * Events from {@link ChatClient} to the user interface. Methods are called from
 * background threads; implementations must hop to the Swing thread themselves
 * (the GUI uses {@code SwingUtilities.invokeLater}).
 */
public interface ChatClientListener {

    void onStateChanged(ConnectionState state, String detail);

    /** A message to display (chat, private or system). */
    void onMessage(ChatMessage message);

    void onUserList(List<String> users);

    /** Previously saved messages for the user that just connected. */
    void onHistoryLoaded(List<ChatMessage> history);

    /** A connection attempt failed for good (no further automatic retries). */
    void onConnectFailed(String reason);
}
