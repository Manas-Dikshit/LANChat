package server;

import common.Message;
import common.MessageType;
import common.ProtocolException;
import common.ProtocolParser;
import model.User;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Serves one client connection. {@link #run()} reads and handles incoming
 * messages on its own pool thread; a second pool task ({@link #writeLoop()})
 * drains a bounded outbound queue, so a slow client can never block the server
 * or other clients.
 */
final class ClientHandler implements Runnable {

    static final int HANDSHAKE_TIMEOUT_MS = 10_000;
    /** The client sends a PING every 10 s, so 30 s of silence means the connection is dead. */
    static final int IDLE_TIMEOUT_MS = 30_000;
    private static final int QUEUE_CAPACITY = 1000;
    private static final int MAX_MALFORMED = 10;
    private static final String POISON = "\u0000";

    private final Socket socket;
    private final ServerManager manager;
    private final ExecutorService pool;
    private final BlockingQueue<String> outbound = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicInteger messagesSent = new AtomicInteger();
    private final String remoteAddress;
    private final long connectedAt = System.currentTimeMillis();

    private volatile String username;
    private volatile boolean registered;
    private volatile boolean closing;
    private volatile boolean writerStarted;
    private BufferedReader in;
    private BufferedWriter out;

    ClientHandler(Socket socket, ServerManager manager, ExecutorService pool) {
        this.socket = socket;
        this.manager = manager;
        this.pool = pool;
        this.remoteAddress = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
    }

    String getUsername() {
        return username;
    }

    String getRemoteAddress() {
        return remoteAddress;
    }

    boolean isRegistered() {
        return registered;
    }

    void markRegistered() {
        registered = true;
    }

    void countMessage() {
        messagesSent.incrementAndGet();
    }

    User toUser() {
        return new User(username, remoteAddress, connectedAt, messagesSent.get());
    }

    @Override
    public void run() {
        String reason = "connection closed";
        try {
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            manager.log("Connection from " + remoteAddress);
            if (!handshake()) {
                return;
            }
            socket.setSoTimeout(IDLE_TIMEOUT_MS);
            writerStarted = true;
            pool.execute(this::writeLoop);
            reason = readLoop();
        } catch (SocketTimeoutException e) {
            reason = "timed out";
        } catch (IOException e) {
            reason = e.getMessage() == null ? "connection error" : e.getMessage();
        } catch (RuntimeException e) {
            reason = "internal error: " + e;
        } finally {
            closeNow();
            manager.unregister(this, reason);
            manager.removeConnection(this);
            if (!registered) {
                manager.log("Connection from " + remoteAddress + " closed (" + reason + ")");
            }
        }
    }

    // ------------------------------------------------------------------ handshake

    private boolean handshake() throws IOException {
        String line = ProtocolParser.readLine(in);
        if (line == null) {
            return false;
        }
        Message m;
        try {
            m = ProtocolParser.decode(line);
        } catch (ProtocolException e) {
            return reject("BAD_REQUEST", "Malformed join request.");
        }
        if (m.type() != MessageType.JOIN) {
            return reject("BAD_REQUEST", "Expected JOIN as the first message.");
        }
        String version = m.field(1);
        if (!version.isEmpty() && !version.equals(Integer.toString(ProtocolParser.PROTOCOL_VERSION))) {
            return reject("VERSION", "Unsupported protocol version.");
        }
        String name = m.field(0).trim();
        String error = ProtocolParser.validateUsername(name);
        if (error != null) {
            return reject("INVALID_USERNAME", error);
        }
        username = name;
        if (!manager.register(this)) {
            username = null;
            return reject("USERNAME_TAKEN", "The username '" + name + "' is already in use.");
        }
        return true;
    }

    private boolean reject(String code, String text) throws IOException {
        out.write(ProtocolParser.encode(Message.of(MessageType.JOIN_FAILED, code, text)));
        out.write('\n');
        out.flush();
        manager.log("Rejected " + remoteAddress + ": " + text);
        return false;
    }

    // ------------------------------------------------------------------ reading

    private String readLoop() throws IOException {
        int malformed = 0;
        while (!closed.get()) {
            String line = ProtocolParser.readLine(in);
            if (line == null) {
                return "client closed the connection";
            }
            try {
                if (!handle(ProtocolParser.decode(line))) {
                    return "client disconnected";
                }
            } catch (ProtocolException e) {
                send(Message.of(MessageType.ERROR, "Malformed message: " + e.getMessage()));
                if (++malformed >= MAX_MALFORMED) {
                    return "too many malformed messages";
                }
            }
        }
        return "closed by server";
    }

    /** Handles one message; returns false if the client asked to disconnect. */
    private boolean handle(Message m) {
        switch (m.type()) {
            case CHAT -> {
                String text = ProtocolParser.sanitizeText(m.field(0));
                if (text.isEmpty()) {
                    return true; // empty messages are silently ignored
                }
                if (text.length() > ProtocolParser.MAX_MESSAGE_LENGTH) {
                    send(Message.of(MessageType.ERROR,
                            "Message too long (maximum " + ProtocolParser.MAX_MESSAGE_LENGTH + " characters)."));
                } else {
                    manager.broadcastChat(this, text);
                }
            }
            case PRIVATE -> {
                String target = m.field(0).trim();
                String text = ProtocolParser.sanitizeText(m.field(1));
                if (text.isEmpty()) {
                    return true;
                }
                if (text.length() > ProtocolParser.MAX_MESSAGE_LENGTH) {
                    send(Message.of(MessageType.ERROR,
                            "Message too long (maximum " + ProtocolParser.MAX_MESSAGE_LENGTH + " characters)."));
                } else if (target.equalsIgnoreCase(username)) {
                    send(Message.of(MessageType.ERROR, "You cannot send a private message to yourself."));
                } else if (ProtocolParser.validateUsername(target) != null || !manager.sendPrivate(this, target, text)) {
                    String shown = target.length() > ProtocolParser.MAX_USERNAME_LENGTH
                            ? target.substring(0, ProtocolParser.MAX_USERNAME_LENGTH) : target;
                    send(Message.of(MessageType.ERROR, "User '" + shown + "' is not online."));
                }
            }
            case PING -> send(Message.of(MessageType.PONG));
            case DISCONNECT -> {
                return false;
            }
            default -> send(Message.of(MessageType.ERROR, "Unsupported message type: " + m.type()));
        }
        return true;
    }

    // ------------------------------------------------------------------ writing

    /** Queues a message for this client. Never blocks. */
    void send(Message m) {
        if (closed.get() || closing) {
            return;
        }
        if (!outbound.offer(ProtocolParser.encode(m))) {
            manager.log(username + " is not reading messages fast enough; disconnecting");
            closeNow();
        }
    }

    private void writeLoop() {
        try {
            while (true) {
                String line = outbound.take();
                if (POISON.equals(line)) {
                    break;
                }
                out.write(line);
                out.write('\n');
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // the client is gone; the reader thread will clean up
        } finally {
            closeNow();
        }
    }

    /** Sends everything that is already queued, then closes the connection. */
    void closeAfterFlush() {
        if (!writerStarted) {
            closeNow();
            return;
        }
        closing = true;
        if (!outbound.offer(POISON)) {
            closeNow();
        }
    }

    /** Closes the socket immediately and releases the writer thread. */
    void closeNow() {
        closed.set(true);
        outbound.clear();
        outbound.offer(POISON);
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing more to do
        }
    }
}
