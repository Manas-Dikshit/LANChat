package utils;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntSupplier;

/**
 * Optional UDP broadcast discovery on the local subnet. Servers answer
 * {@code LANCHAT_DISCOVER} datagrams with {@code LANCHAT_SERVER|tcpPort|name|users}.
 * Manual IP entry always remains available as the reliable fallback.
 */
public final class Discovery {

    public static final int DISCOVERY_PORT = 45678;
    private static final String REQUEST = "LANCHAT_DISCOVER";
    private static final String RESPONSE = "LANCHAT_SERVER";

    /** A server found on the network. */
    public record Found(String host, int port, String name, int users) {
        @Override
        public String toString() {
            return host + ":" + port + "   (" + name + ", " + users + " online)";
        }
    }

    private Discovery() {
    }

    /** Runs on the server side and answers discovery requests. */
    public static final class Responder implements AutoCloseable {
        private final int udpPort;
        private final int tcpPort;
        private final String name;
        private final IntSupplier userCount;
        private DatagramSocket socket;
        private Thread thread;

        public Responder(int udpPort, int tcpPort, String name, IntSupplier userCount) {
            this.udpPort = udpPort;
            this.tcpPort = tcpPort;
            this.name = name.replace('|', ' ');
            this.userCount = userCount;
        }

        public void start() throws IOException {
            socket = new DatagramSocket(null);
            try {
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(udpPort));
            } catch (IOException e) {
                socket.close();
                throw e;
            }
            thread = new Thread(this::run, "lanchat-discovery");
            thread.setDaemon(true);
            thread.start();
        }

        private void run() {
            byte[] buf = new byte[256];
            while (!socket.isClosed()) {
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    socket.receive(p);
                    String text = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).trim();
                    if (REQUEST.equals(text)) {
                        byte[] reply = (RESPONSE + "|" + tcpPort + "|" + name + "|" + userCount.getAsInt())
                                .getBytes(StandardCharsets.UTF_8);
                        socket.send(new DatagramPacket(reply, reply.length, p.getSocketAddress()));
                    }
                } catch (IOException e) {
                    if (socket.isClosed()) {
                        return;
                    }
                }
            }
        }

        @Override
        public void close() {
            if (socket != null) {
                socket.close();
            }
        }
    }

    public static List<Found> scan(int timeoutMillis) {
        return scan(DISCOVERY_PORT, timeoutMillis);
    }

    /** Broadcasts a discovery request and collects replies for {@code timeoutMillis}. Blocking. */
    public static List<Found> scan(int udpPort, int timeoutMillis) {
        List<Found> found = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            byte[] req = REQUEST.getBytes(StandardCharsets.UTF_8);
            Set<InetAddress> targets = new LinkedHashSet<>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            try {
                for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!ni.isUp() || ni.isLoopback()) {
                        continue;
                    }
                    for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                        if (ia.getBroadcast() != null) {
                            targets.add(ia.getBroadcast());
                        }
                    }
                }
            } catch (SocketException ignored) {
                // use whatever targets we have
            }
            targets.add(InetAddress.getLoopbackAddress());
            for (InetAddress t : targets) {
                try {
                    socket.send(new DatagramPacket(req, req.length, t, udpPort));
                } catch (IOException ignored) {
                    // some interfaces refuse broadcasts; try the others
                }
            }
            long deadline = System.currentTimeMillis() + timeoutMillis;
            byte[] buf = new byte[512];
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                socket.setSoTimeout((int) left);
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(p);
                } catch (SocketTimeoutException e) {
                    break;
                }
                String[] parts = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).split("\\|", -1);
                if (parts.length < 4 || !RESPONSE.equals(parts[0])) {
                    continue;
                }
                try {
                    int port = Integer.parseInt(parts[1]);
                    int users = Integer.parseInt(parts[3]);
                    String host = p.getAddress().getHostAddress();
                    if (seen.add(host + ":" + port)) {
                        found.add(new Found(host, port, parts[2], users));
                    }
                } catch (NumberFormatException ignored) {
                    // ignore malformed reply
                }
            }
        } catch (IOException e) {
            // no usable socket: return what we have (nothing)
        }
        return found;
    }
}
