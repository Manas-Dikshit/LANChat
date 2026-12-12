package client;

import common.Message;
import common.ProtocolParser;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One TCP connection to the server: the socket, a receiver task, a sender task
 * and a heartbeat. All three run on a small private thread pool that is shut
 * down when the connection closes.
 */
final class ClientConnection {

    /** Receives events from the connection. Called from the connection's threads. */
    interface Listener {
        void onMessage(ClientConnection source, Message message);

        /** The connection ended without {@link #close()} being called (error or server closed it). */
        void onLost(ClientConnection source, String reason);
    }

    static final int READ_TIMEOUT_MS = 30_000;
    static final int PING_INTERVAL_SECONDS = 10;
    private static final int QUEUE_CAPACITY = 500;

    private final String host;
    private final int port;
    private final Listener listener;
    private final BlockingQueue<String> outbound = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean closed = new AtomicBoolean();
    private Socket socket;
    private BufferedReader in;
    private BufferedWriter out;
    private volatile ScheduledExecutorService pool;

    ClientConnection(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    /** Opens the socket (blocking, bounded by the timeout). Call {@link #close()} if this throws. */
    void open(int connectTimeoutMs) throws IOException {
        Socket s = new Socket();
        socket = s;
        s.connect(new InetSocketAddress(host, port), connectTimeoutMs);
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.setSoTimeout(READ_TIMEOUT_MS);
        in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
    }

    /** Starts the receiver, sender and heartbeat tasks. */
    void start() {
        AtomicInteger n = new AtomicInteger();
        ScheduledExecutorService p = Executors.newScheduledThreadPool(3, r -> {
            Thread t = new Thread(r, "lanchat-client-io-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        pool = p;
        p.execute(new MessageReceiver(in, m -> listener.onMessage(this, m), this::fail));
        p.execute(new MessageSender(out, outbound, this::close, this::fail));
        p.scheduleAtFixedRate(() -> send(Message.of(common.MessageType.PING)),
                PING_INTERVAL_SECONDS, PING_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** Queues a message. Never blocks. Returns false if the connection is closed or the queue is full. */
    boolean send(Message message) {
        if (closed.get()) {
            return false;
        }
        if (!outbound.offer(ProtocolParser.encode(message))) {
            fail("the send queue is full");
            return false;
        }
        return true;
    }

    /** Sends a final message, flushes the queue, then closes. Falls back to a hard close after 2 s. */
    void closeGracefully(Message last) {
        ScheduledExecutorService p = pool;
        if (p == null || closed.get()) {
            close();
            return;
        }
        outbound.offer(ProtocolParser.encode(last));
        outbound.offer(MessageSender.CLOSE_MARKER);
        try {
            p.schedule(this::close, 2, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            close();
        }
    }

    /** Closes silently (no {@link Listener#onLost} callback). Idempotent. */
    void close() {
        if (closed.compareAndSet(false, true)) {
            cleanup();
        }
    }

    private void fail(String reason) {
        if (closed.compareAndSet(false, true)) {
            cleanup();
            listener.onLost(this, reason);
        }
    }

    private void cleanup() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // already closed
        }
        ScheduledExecutorService p = pool;
        if (p != null) {
            p.shutdownNow();
        }
    }
}
