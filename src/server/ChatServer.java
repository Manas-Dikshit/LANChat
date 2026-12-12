package server;

import model.User;
import utils.Discovery;
import utils.NetworkUtils;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import common.Message;
import common.MessageType;
import common.ProtocolParser;

/**
 * The chat server: owns the {@link ServerSocket}, the accept loop and the
 * thread pool. Instances are single-use per run; create a new one to restart.
 *
 * <p>Run without GUI: {@code java -cp out server.ChatServer [port]}
 */
public final class ChatServer {

    public static final int DEFAULT_PORT = 5000;
    public static final int MAX_CLIENTS = 50;

    private final ServerManager manager;
    private final ServerListener listener;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private Discovery.Responder responder;
    private volatile boolean running;
    private volatile long startedAt;
    private boolean discoveryEnabled = true;

    public ChatServer(ServerListener listener) {
        this.listener = listener;
        this.manager = new ServerManager(listener);
    }

    /** Enables or disables UDP discovery (must be called before {@link #start(int)}). */
    public void setDiscoveryEnabled(boolean enabled) {
        this.discoveryEnabled = enabled;
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        ServerSocket s = serverSocket;
        return s == null ? -1 : s.getLocalPort();
    }

    public long getUptimeMillis() {
        return running ? System.currentTimeMillis() - startedAt : 0;
    }

    public List<User> snapshotUsers() {
        return manager.snapshot();
    }

    public int getUserCount() {
        return manager.userCount();
    }

    /** Starts listening. Use port 0 to let the operating system choose a free port. */
    public synchronized void start(int port) throws IOException {
        if (running) {
            throw new IllegalStateException("Server is already running.");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 0 and 65535.");
        }
        ServerSocket ss = new ServerSocket();
        try {
            ss.bind(new InetSocketAddress(port), 50);
        } catch (IOException e) {
            ss.close();
            throw e;
        }
        serverSocket = ss;
        AtomicInteger counter = new AtomicInteger();
        pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "lanchat-server-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        startedAt = System.currentTimeMillis();
        running = true;
        pool.execute(this::acceptLoop);

        manager.log("Server started, listening on TCP port " + ss.getLocalPort());
        for (NetworkUtils.LocalAddress a : NetworkUtils.getLocalIPv4Addresses()) {
            manager.log("  Clients can connect to " + a.ip() + ":" + ss.getLocalPort() + "  (" + a.interfaceName() + ")");
        }
        if (discoveryEnabled) {
            try {
                responder = new Discovery.Responder(Discovery.DISCOVERY_PORT, ss.getLocalPort(), hostName(), manager::userCount);
                responder.start();
                manager.log("LAN discovery enabled (UDP " + Discovery.DISCOVERY_PORT + ")");
            } catch (IOException e) {
                responder = null;
                manager.log("LAN discovery unavailable: " + e.getMessage() + " (manual IP connection still works)");
            }
        }
        listener.onRunningChanged(true);
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return "LAN Chat Server";
        }
    }

    private void acceptLoop() {
        while (running) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                if (!running || serverSocket.isClosed()) {
                    return;
                }
                manager.log("Accept failed: " + e.getMessage());
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ie) {
                    return;
                }
                continue;
            }
            if (manager.connectionCount() >= MAX_CLIENTS) {
                rejectFull(socket);
                continue;
            }
            ClientHandler handler = new ClientHandler(socket, manager, pool);
            manager.addConnection(handler);
            try {
                pool.execute(handler);
            } catch (RejectedExecutionException e) {
                manager.removeConnection(handler);
                closeQuietly(socket);
                return;
            }
        }
    }

    private void rejectFull(Socket socket) {
        manager.log("Rejected " + socket.getInetAddress().getHostAddress() + ": server is full");
        try {
            socket.setSoTimeout(2000);
            socket.getOutputStream().write((ProtocolParser.encode(Message.of(MessageType.JOIN_FAILED, "SERVER_FULL",
                    "The server is full (" + MAX_CLIENTS + " connections).")) + "\n").getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
        } catch (IOException ignored) {
            // the client already went away
        } finally {
            closeQuietly(socket);
        }
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }

    /** Stops accepting, notifies all clients, and releases every thread and socket. */
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        manager.log("Stopping server...");
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // already closed
        }
        if (responder != null) {
            responder.close();
            responder = null;
        }
        manager.shutdownAll();
        pool.shutdown();
        try {
            if (!pool.awaitTermination(3, TimeUnit.SECONDS)) {
                manager.closeAllNow();
                pool.shutdownNow();
                pool.awaitTermination(2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            manager.closeAllNow();
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        manager.log("Server stopped.");
        listener.onRunningChanged(false);
    }

    /** Headless mode: {@code java -cp out server.ChatServer [port]}. */
    public static void main(String[] args) throws Exception {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try {
                port = NetworkUtils.parsePort(args[0]);
            } catch (IllegalArgumentException e) {
                System.err.println(e.getMessage());
                System.exit(2);
            }
        }
        ChatServer server = new ChatServer(new ServerListener() {
            @Override
            public void onLog(String line) {
                System.out.println(line);
            }
        });
        try {
            server.start(port);
        } catch (IOException e) {
            System.err.println("Cannot start server on port " + port + ": " + e.getMessage());
            System.exit(1);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        new CountDownLatch(1).await();
    }
}
