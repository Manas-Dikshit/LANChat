package client;

import common.Message;
import common.MessageType;
import common.ProtocolParser;
import model.ChatMessage;
import utils.FileManager;
import utils.NetworkUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Client-side logic with no Swing code: connection state machine, join
 * handshake, automatic reconnect, slash commands, online-user tracking and
 * chat history. The user interface implements {@link ChatClientListener}.
 *
 * <p>Threading: connection attempts and reconnect timers run on one control
 * thread; incoming messages arrive on the connection's receiver thread. User
 * actions ({@link #disconnect()}, {@link #submitInput(String)}) may be called
 * from any thread and never block on the network.
 */
public final class ChatClient implements ClientConnection.Listener {

    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final int JOIN_TIMEOUT_SECONDS = 8;
    /** Seconds to wait before each automatic reconnect attempt after an unexpected disconnect. */
    static final int[] RECONNECT_DELAYS = {2, 3, 5, 5, 8, 8, 10, 10};
    private static final int HISTORY_MESSAGES = 300;

    private record Failure(String text, boolean retryable) {
    }

    private static final Failure CANCELLED = new Failure("cancelled", false);

    private final ChatClientListener ui;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "lanchat-client-control");
        t.setDaemon(true);
        return t;
    });
    /** Incremented whenever the user connects/disconnects or a connection is lost; stale work checks it. */
    private final AtomicInteger epoch = new AtomicInteger();
    private final NavigableSet<String> users = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    private volatile ConnectionState state = ConnectionState.DISCONNECTED;
    private volatile ClientConnection connection;
    private volatile CompletableFuture<Message> pendingJoin;
    private volatile ScheduledFuture<?> reconnectTask;
    private volatile String host;
    private volatile int port;
    private volatile String username;
    private volatile String historyLoadedFor;
    private volatile boolean historyWarned;
    private volatile int reconnectAttempt;

    public ChatClient(ChatClientListener ui) {
        this.ui = ui;
    }

    // ------------------------------------------------------------------ public API

    public ConnectionState getState() {
        return state;
    }

    public String getUsername() {
        return username;
    }

    public boolean hasPreviousSession() {
        return host != null;
    }

    /**
     * Validates the input and starts connecting in the background.
     *
     * @return an error message if the input is invalid, otherwise {@code null}
     */
    public String connect(String hostText, String portText, String usernameText) {
        String error = NetworkUtils.validateHost(hostText);
        if (error != null) {
            return error;
        }
        int p;
        try {
            p = NetworkUtils.parsePort(portText);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        String name = usernameText == null ? "" : usernameText.trim();
        error = ProtocolParser.validateUsername(name);
        if (error != null) {
            return error;
        }
        if (state != ConnectionState.DISCONNECTED) {
            return "Already connected or connecting. Disconnect first.";
        }
        this.host = hostText.trim();
        this.port = p;
        this.username = name;
        startManualAttempt();
        return null;
    }

    /** Drops the current connection (if any) and connects again with the last settings. */
    public void reconnect() {
        if (host == null) {
            notice("There is no previous connection to reconnect to.");
            return;
        }
        stopAll();
        startManualAttempt();
    }

    public void disconnect() {
        stopAll();
        if (state != ConnectionState.DISCONNECTED) {
            setState(ConnectionState.DISCONNECTED, "Disconnected");
            notice("Disconnected from the server.");
        }
    }

    /** Releases all resources; the client cannot be used afterwards. */
    public void shutdown() {
        stopAll();
        scheduler.shutdown();
        try {
            Thread.sleep(150); // let the DISCONNECT notice leave the queue
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Handles text typed by the user: a chat message or a slash command. */
    public void submitInput(String raw) {
        String text = ProtocolParser.sanitizeText(raw);
        if (text.isEmpty()) {
            return;
        }
        if (text.startsWith("//")) {
            text = text.substring(1); // "//hello" sends "/hello" as a normal message
        } else if (text.startsWith("/")) {
            handleCommand(text);
            return;
        }
        if (state != ConnectionState.CONNECTED) {
            notice("You are not connected to a server.");
            return;
        }
        if (text.length() > ProtocolParser.MAX_MESSAGE_LENGTH) {
            notice("Message too long (" + text.length() + "/" + ProtocolParser.MAX_MESSAGE_LENGTH + " characters).");
            return;
        }
        send(Message.of(MessageType.CHAT, text));
    }

    // ------------------------------------------------------------------ commands

    private void handleCommand(String text) {
        String[] parts = text.split("\\s+", 3);
        String command = parts[0].toLowerCase(Locale.ROOT);
        switch (command) {
            case "/msg", "/w", "/pm" -> {
                if (parts.length < 3 || parts[2].isBlank()) {
                    notice("Usage: /msg <username> <message>");
                } else if (state != ConnectionState.CONNECTED) {
                    notice("You are not connected to a server.");
                } else if (parts[1].equalsIgnoreCase(username)) {
                    notice("You cannot send a private message to yourself.");
                } else if (parts[2].length() > ProtocolParser.MAX_MESSAGE_LENGTH) {
                    notice("Message too long (" + parts[2].length() + "/" + ProtocolParser.MAX_MESSAGE_LENGTH + " characters).");
                } else {
                    send(Message.of(MessageType.PRIVATE, parts[1], parts[2]));
                }
            }
            case "/users" -> {
                List<String> names = userSnapshot();
                notice(names.isEmpty() ? "Not connected." : "Online (" + names.size() + "): " + String.join(", ", names));
            }
            case "/help" -> notice("Commands: /msg <user> <text> (private message), /users (list online users), "
                    + "/help. Start a message with // to send a leading slash.");
            default -> notice("Invalid command: " + command + ". Type /help for the list of commands.");
        }
    }

    private void send(Message m) {
        ClientConnection c = connection;
        if (c == null || !c.send(m)) {
            notice("Message not sent: the connection is not available.");
        }
    }

    // ------------------------------------------------------------------ connecting

    private void startManualAttempt() {
        final int myEpoch = epoch.incrementAndGet();
        cancelReconnect();
        setState(ConnectionState.CONNECTING, "Connecting to " + host + ":" + port + "...");
        scheduler.execute(() -> {
            Failure failure = attemptConnect(myEpoch);
            if (failure == null || failure == CANCELLED || epoch.get() != myEpoch) {
                return;
            }
            setState(ConnectionState.DISCONNECTED, failure.text());
            notice("Could not connect: " + failure.text());
            ui.onConnectFailed(failure.text());
        });
    }

    /**
     * Opens a connection and performs the JOIN handshake. Blocks the control thread
     * for at most ~13 s. Returns {@code null} on success (the receiver thread then
     * switches the state to CONNECTED), otherwise the failure.
     */
    private Failure attemptConnect(int myEpoch) {
        ClientConnection c = new ClientConnection(host, port, this);
        CompletableFuture<Message> join = new CompletableFuture<>();
        pendingJoin = join;
        try {
            c.open(CONNECT_TIMEOUT_MS);
        } catch (IOException e) {
            c.close();
            return epoch.get() != myEpoch ? CANCELLED : new Failure(describe(e), true);
        }
        synchronized (this) {
            if (epoch.get() != myEpoch) {
                c.close();
                return CANCELLED;
            }
            connection = c;
        }
        c.start();
        c.send(Message.of(MessageType.JOIN, username, Integer.toString(ProtocolParser.PROTOCOL_VERSION)));
        try {
            Message reply = join.get(JOIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (reply.type() == MessageType.JOIN_FAILED) {
                dropConnection(c);
                String code = reply.field(0);
                boolean retryable = code.equals("USERNAME_TAKEN") || code.equals("SERVER_FULL");
                return new Failure(reply.field(1).isEmpty() ? "The server rejected the connection." : reply.field(1), retryable);
            }
            return null;
        } catch (TimeoutException e) {
            join.completeExceptionally(e);
            dropConnection(c);
            return new Failure("The server did not respond. Is it a LAN Chat server?", true);
        } catch (ExecutionException e) {
            dropConnection(c);
            String reason = e.getCause() == null ? "connection failed" : e.getCause().getMessage();
            return epoch.get() != myEpoch ? CANCELLED : new Failure(capitalize(reason), true);
        } catch (CancellationException e) {
            dropConnection(c);
            return CANCELLED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            dropConnection(c);
            return CANCELLED;
        }
    }

    private synchronized void dropConnection(ClientConnection c) {
        if (connection == c) {
            connection = null;
        }
        c.close();
    }

    private static String describe(IOException e) {
        String name = e.getClass().getSimpleName();
        return switch (name) {
            case "ConnectException" -> "Connection refused. Check the IP address and port, and that the server is running "
                    + "and not blocked by a firewall.";
            case "SocketTimeoutException" -> "Connection timed out. Check the IP address and the firewall on the server computer.";
            case "UnknownHostException" -> "Unknown host: " + e.getMessage();
            case "NoRouteToHostException" -> "No route to host. Are both computers on the same network?";
            default -> capitalize(e.getMessage() == null ? name : e.getMessage());
        };
    }

    private static String capitalize(String s) {
        return s == null || s.isEmpty() ? "Connection failed" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ stopping / reconnecting

    private synchronized void stopAll() {
        epoch.incrementAndGet();
        cancelReconnect();
        CompletableFuture<Message> join = pendingJoin;
        if (join != null) {
            join.cancel(true);
        }
        ClientConnection c = connection;
        connection = null;
        if (c != null) {
            c.closeGracefully(Message.of(MessageType.DISCONNECT, "Client left"));
        }
        clearUsers();
    }

    private void cancelReconnect() {
        ScheduledFuture<?> task = reconnectTask;
        if (task != null) {
            task.cancel(false);
            reconnectTask = null;
        }
    }

    private void handleLost(ClientConnection source, String reason) {
        final int myEpoch;
        synchronized (this) {
            if (source != connection) {
                return;
            }
            connection = null;
            myEpoch = epoch.incrementAndGet();
            clearUsers();
        }
        notice("Connection lost: " + reason);
        reconnectAttempt = 0;
        scheduleReconnect(myEpoch);
    }

    private void scheduleReconnect(int myEpoch) {
        if (epoch.get() != myEpoch) {
            return;
        }
        if (reconnectAttempt >= RECONNECT_DELAYS.length) {
            setState(ConnectionState.DISCONNECTED, "Could not reconnect");
            notice("Gave up reconnecting after " + RECONNECT_DELAYS.length + " attempts. Press Reconnect to try again.");
            return;
        }
        final int attempt = ++reconnectAttempt;
        int delay = RECONNECT_DELAYS[attempt - 1];
        setState(ConnectionState.RECONNECTING, "Reconnecting in " + delay + "s (attempt " + attempt + "/" + RECONNECT_DELAYS.length + ")");
        reconnectTask = scheduler.schedule(() -> {
            if (epoch.get() != myEpoch) {
                return;
            }
            setState(ConnectionState.RECONNECTING, "Reconnecting (attempt " + attempt + "/" + RECONNECT_DELAYS.length + ")...");
            Failure failure = attemptConnect(myEpoch);
            if (failure == null || failure == CANCELLED || epoch.get() != myEpoch) {
                return;
            }
            if (failure.retryable()) {
                scheduleReconnect(myEpoch);
            } else {
                setState(ConnectionState.DISCONNECTED, failure.text());
                notice("Could not reconnect: " + failure.text());
                ui.onConnectFailed(failure.text());
            }
        }, delay, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ connection events

    @Override
    public void onMessage(ClientConnection source, Message m) {
        if (source != connection) {
            return;
        }
        switch (m.type()) {
            case JOIN_SUCCESS -> {
                CompletableFuture<Message> join = pendingJoin;
                if (join != null && join.complete(m)) {
                    onJoined(m);
                }
            }
            case JOIN_FAILED -> {
                CompletableFuture<Message> join = pendingJoin;
                if (join != null) {
                    join.complete(m);
                }
            }
            case USER_LIST -> {
                synchronized (users) {
                    users.clear();
                    users.addAll(m.fields());
                }
                publishUsers();
            }
            case USER_JOINED -> {
                synchronized (users) {
                    users.add(m.field(0));
                }
                publishUsers();
                record(ChatMessage.system(m.field(0) + " joined the chat."), true);
            }
            case USER_LEFT -> {
                synchronized (users) {
                    users.remove(m.field(0));
                }
                publishUsers();
                record(ChatMessage.system(m.field(0) + " left the chat."), true);
            }
            case CHAT -> record(ChatMessage.chat(m.field(0), m.field(2), parseTime(m.field(1))), true);
            case PRIVATE -> record(ChatMessage.privateMessage(m.field(0), m.field(1), m.field(3), parseTime(m.field(2))), true);
            case SYSTEM -> notice(m.field(0));
            case ERROR -> notice(m.field(0));
            case DISCONNECT -> notice(m.field(0).isEmpty() ? "The server closed the connection." : m.field(0));
            case PING -> source.send(Message.of(MessageType.PONG));
            default -> {
                // PONG and anything unexpected need no action
            }
        }
    }

    @Override
    public void onLost(ClientConnection source, String reason) {
        if (source != connection) {
            return;
        }
        CompletableFuture<Message> join = pendingJoin;
        if (join != null && !join.isDone()) {
            join.completeExceptionally(new IOException(reason)); // the attempt in progress reports it
            return;
        }
        scheduler.execute(() -> handleLost(source, reason));
    }

    private void onJoined(Message m) {
        username = m.field(0);
        reconnectAttempt = 0;
        loadHistoryOnce();
        notice("Connected to " + host + ":" + port + " as " + username + ".");
        setState(ConnectionState.CONNECTED, "Connected to " + host + ":" + port);
    }

    private void loadHistoryOnce() {
        String name = username;
        if (name.equalsIgnoreCase(historyLoadedFor)) {
            return;
        }
        historyLoadedFor = name;
        try {
            ui.onHistoryLoaded(FileManager.loadHistory(name, HISTORY_MESSAGES));
        } catch (IOException e) {
            notice("Could not read chat history: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static long parseTime(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return System.currentTimeMillis();
        }
    }

    /** Shows a message and optionally appends it to the history file. */
    private void record(ChatMessage message, boolean persist) {
        ui.onMessage(message);
        String name = username;
        if (persist && name != null) {
            try {
                FileManager.appendHistory(name, message);
            } catch (IOException e) {
                if (!historyWarned) {
                    historyWarned = true;
                    notice("Could not save chat history: " + e.getMessage());
                }
            }
        }
    }

    /** Local system notice (not saved). */
    private void notice(String text) {
        ui.onMessage(ChatMessage.system(ProtocolParser.sanitizeText(text)));
    }

    private synchronized void setState(ConnectionState newState, String detail) {
        state = newState;
        ui.onStateChanged(newState, detail);
    }

    private List<String> userSnapshot() {
        synchronized (users) {
            return new ArrayList<>(users);
        }
    }

    private void publishUsers() {
        ui.onUserList(userSnapshot());
    }

    private void clearUsers() {
        synchronized (users) {
            users.clear();
        }
        publishUsers();
    }
}
