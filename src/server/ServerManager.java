package server;

import common.Message;
import common.MessageType;
import model.User;
import utils.DateTimeUtils;
import utils.FileManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe registry of connected clients plus the broadcast, private
 * message and logging logic.
 *
 * <p>All operations that change the user set or fan a message out to the users
 * hold one lock. Handlers only enqueue into per-client outbound queues while the
 * lock is held (never blocking on a socket), so every client observes joins,
 * leaves and chat messages in the same order.
 */
public final class ServerManager {

    private final Map<String, ClientHandler> clients = new ConcurrentHashMap<>();
    private final Set<ClientHandler> connections = ConcurrentHashMap.newKeySet();
    private final Object lock = new Object();
    private final ServerListener listener;
    private volatile boolean logFileFailed;

    public ServerManager(ServerListener listener) {
        this.listener = listener;
    }

    private static String key(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ connections

    void addConnection(ClientHandler h) {
        connections.add(h);
    }

    void removeConnection(ClientHandler h) {
        connections.remove(h);
    }

    int connectionCount() {
        return connections.size();
    }

    public int userCount() {
        return clients.size();
    }

    // ------------------------------------------------------------------ users

    /** Atomically claims the handler's username. Returns false if it is already taken. */
    boolean register(ClientHandler h) {
        String name = h.getUsername();
        synchronized (lock) {
            if (clients.putIfAbsent(key(name), h) != null) {
                return false;
            }
            h.markRegistered();
            h.send(Message.of(MessageType.JOIN_SUCCESS, name, "Welcome to LAN Chat, " + name + "!"));
            h.send(userListMessage());
            Message joined = Message.of(MessageType.USER_JOINED, name);
            for (ClientHandler other : clients.values()) {
                if (other != h) {
                    other.send(joined);
                }
            }
        }
        log(name + " joined from " + h.getRemoteAddress() + " (" + clients.size() + " online)");
        listener.onUsersChanged();
        return true;
    }

    void unregister(ClientHandler h, String reason) {
        boolean removed = false;
        synchronized (lock) {
            if (h.isRegistered()) {
                removed = clients.remove(key(h.getUsername()), h);
                if (removed) {
                    Message left = Message.of(MessageType.USER_LEFT, h.getUsername());
                    for (ClientHandler other : clients.values()) {
                        other.send(left);
                    }
                }
            }
        }
        if (removed) {
            log(h.getUsername() + " left (" + reason + "); " + clients.size() + " online");
            listener.onUsersChanged();
        }
    }

    private Message userListMessage() {
        List<String> names = new ArrayList<>();
        for (ClientHandler h : clients.values()) {
            names.add(h.getUsername());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return Message.ofList(MessageType.USER_LIST, names);
    }

    public List<User> snapshot() {
        List<User> users = new ArrayList<>();
        for (ClientHandler h : clients.values()) {
            users.add(h.toUser());
        }
        users.sort(Comparator.comparing(User::username, String.CASE_INSENSITIVE_ORDER));
        return users;
    }

    // ------------------------------------------------------------------ messaging

    void broadcastChat(ClientHandler from, String text) {
        synchronized (lock) {
            Message m = Message.of(MessageType.CHAT, from.getUsername(),
                    Long.toString(System.currentTimeMillis()), text);
            for (ClientHandler h : clients.values()) {
                h.send(m);
            }
        }
        from.countMessage();
        log("CHAT " + from.getUsername() + ": " + (text.length() > 80 ? text.substring(0, 80) + "..." : text));
    }

    /** Delivers a private message to the recipient and echoes it to the sender. Returns false if the recipient is offline. */
    boolean sendPrivate(ClientHandler from, String recipient, String text) {
        ClientHandler target;
        synchronized (lock) {
            target = clients.get(key(recipient));
            if (target == null) {
                return false;
            }
            Message m = Message.of(MessageType.PRIVATE, from.getUsername(), target.getUsername(),
                    Long.toString(System.currentTimeMillis()), text);
            target.send(m);
            if (target != from) {
                from.send(m);
            }
        }
        from.countMessage();
        log("PRIVATE " + from.getUsername() + " -> " + target.getUsername() + " (" + text.length() + " chars)");
        return true;
    }

    // ------------------------------------------------------------------ shutdown

    /** Tells every connection that the server is stopping and closes it once the notice is flushed. */
    void shutdownAll() {
        Message bye = Message.of(MessageType.DISCONNECT, "Server is shutting down.");
        for (ClientHandler h : new ArrayList<>(connections)) {
            h.send(bye);
            h.closeAfterFlush();
        }
    }

    void closeAllNow() {
        for (ClientHandler h : new ArrayList<>(connections)) {
            h.closeNow();
        }
    }

    // ------------------------------------------------------------------ logging

    void log(String message) {
        String line = "[" + DateTimeUtils.formatStamp(System.currentTimeMillis()) + "] " + message;
        try {
            FileManager.appendLog(line);
        } catch (IOException e) {
            if (!logFileFailed) {
                logFileFailed = true;
                listener.onLog("[" + DateTimeUtils.formatStamp(System.currentTimeMillis())
                        + "] WARNING: cannot write log file: " + e.getMessage());
            }
        }
        listener.onLog(line);
    }
}
