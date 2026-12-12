package tests;

import client.ChatClient;
import client.ChatClientListener;
import client.ConnectionState;
import common.Message;
import common.MessageType;
import common.ProtocolException;
import common.ProtocolParser;
import model.ChatMessage;
import server.ChatServer;
import server.ServerListener;
import utils.Discovery;
import utils.FileManager;
import utils.NetworkUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Automated, headless test suite (no GUI, no JUnit).
 *
 * <p>Run: {@code java -cp out tests.LanChatTests}
 *
 * <p>Everything here runs over real TCP sockets on this computer. The
 * two-computer test (checklist item 13) must still be done by hand; see TESTING.md.
 */
public final class LanChatTests {

    private static int passed;
    private static int failed;
    private static final String SPECIAL = "Hello | world \\ it's \"quoted\" <b>& naïve — 你好 😀 ñ";

    // ====================================================================== harness

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("  [PASS] " + name);
        } else {
            failed++;
            System.out.println("  [FAIL] " + name);
        }
    }

    private static void section(String title) {
        System.out.println();
        System.out.println(title);
    }

    interface Body {
        void run() throws Exception;
    }

    private static void run(String title, Body body) {
        section(title);
        try {
            body.run();
        } catch (Throwable t) {
            failed++;
            System.out.println("  [FAIL] unexpected exception: " + t);
            t.printStackTrace(System.out);
        }
    }

    private static boolean waitFor(BooleanSupplier condition, long millis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(25);
        }
        return condition.getAsBoolean();
    }

    // ====================================================================== raw protocol client

    /** Minimal client that speaks the wire protocol directly, independent of ChatClient. */
    static final class RawClient implements AutoCloseable {
        final Socket socket;
        final BufferedWriter out;
        final BlockingQueue<Message> inbox = new LinkedBlockingQueue<>();
        volatile boolean eof;

        RawClient(int port) throws IOException {
            socket = new Socket("127.0.0.1", port);
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            Thread t = new Thread(() -> {
                try {
                    String line;
                    while ((line = ProtocolParser.readLine(in)) != null) {
                        try {
                            inbox.add(ProtocolParser.decode(line));
                        } catch (ProtocolException ignored) {
                            // not expected from the server
                        }
                    }
                } catch (IOException ignored) {
                    // closed
                } finally {
                    eof = true;
                }
            });
            t.setDaemon(true);
            t.start();
        }

        static RawClient join(int port, String name) throws Exception {
            RawClient c = new RawClient(port);
            c.send(Message.of(MessageType.JOIN, name, "1"));
            Message ok = c.expect(MessageType.JOIN_SUCCESS, 2000);
            if (ok == null) {
                throw new IllegalStateException("join of " + name + " failed");
            }
            return c;
        }

        void send(Message m) throws IOException {
            sendRaw(ProtocolParser.encode(m));
        }

        void sendRaw(String line) throws IOException {
            out.write(line);
            out.write('\n');
            out.flush();
        }

        /** Returns the next message of the given type (skipping others), or null after the timeout. */
        Message expect(MessageType type, long millis) throws InterruptedException {
            long deadline = System.currentTimeMillis() + millis;
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                Message m = inbox.poll(left, TimeUnit.MILLISECONDS);
                if (m == null) {
                    return null;
                }
                if (m.type() == type) {
                    return m;
                }
            }
        }

        boolean silent(MessageType type, long millis) throws InterruptedException {
            return expect(type, millis) == null;
        }

        /** Discards everything received so far. */
        void drain() {
            inbox.clear();
        }

        @Override
        public void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closed
            }
        }
    }

    // ====================================================================== client listener

    static final class Recorder implements ChatClientListener {
        final List<ChatMessage> messages = Collections.synchronizedList(new ArrayList<>());
        final List<ChatMessage> history = Collections.synchronizedList(new ArrayList<>());
        final List<ConnectionState> states = Collections.synchronizedList(new ArrayList<>());
        volatile ConnectionState state = ConnectionState.DISCONNECTED;
        volatile List<String> users = List.of();
        volatile String failure;

        @Override
        public void onStateChanged(ConnectionState s, String detail) {
            state = s;
            states.add(s);
        }

        @Override
        public void onMessage(ChatMessage m) {
            messages.add(m);
        }

        @Override
        public void onUserList(List<String> u) {
            users = u;
        }

        @Override
        public void onHistoryLoaded(List<ChatMessage> h) {
            history.addAll(h);
        }

        @Override
        public void onConnectFailed(String reason) {
            failure = reason;
        }

        boolean hasMessage(ChatMessage.Kind kind, String contains) {
            synchronized (messages) {
                for (ChatMessage m : messages) {
                    if (m.kind() == kind && m.text().contains(contains)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static ChatServer startServer() throws IOException {
        ChatServer s = new ChatServer(new ServerListener() {
        });
        s.setDiscoveryEnabled(false);
        s.start(0);
        return s;
    }

    // ====================================================================== tests

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("lanchat-test");
        FileManager.setBaseDir(tmp);

        run("Protocol: encoding and decoding", LanChatTests::testProtocol);
        run("Protocol: validation and malformed input", LanChatTests::testValidation);
        run("Utilities: host/port validation", LanChatTests::testNetworkUtils);
        run("History files: save, load, no overwrite, safe paths", LanChatTests::testHistory);
        run("Server: start, join, duplicate and invalid usernames", LanChatTests::testJoin);
        run("Server: global chat, special characters, empty and oversized messages", LanChatTests::testGlobalChat);
        run("Server: private messages", LanChatTests::testPrivate);
        run("Server: malformed packets and heartbeat", LanChatTests::testMalformed);
        run("Server: disconnects (clean and abrupt) update the user list", LanChatTests::testDisconnects);
        run("Server: 15 simultaneous clients keep identical message order", LanChatTests::testConcurrency);
        run("Server: connection limit", LanChatTests::testConnectionLimit);
        run("Server: shutdown notifies clients and the port can be reused", LanChatTests::testShutdownAndRestart);
        run("ChatClient: connect, chat, commands, history, disconnect", LanChatTests::testChatClient);
        run("ChatClient: connection errors", LanChatTests::testClientErrors);
        run("ChatClient: automatic reconnect after server restart", LanChatTests::testReconnect);
        run("Discovery: UDP responder and scanner", LanChatTests::testDiscovery);

        System.out.println();
        System.out.println("==================================================");
        System.out.println("Passed: " + passed + "   Failed: " + failed);
        System.out.println("==================================================");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void testProtocol() throws Exception {
        String[] samples = {
                "", "plain", SPECIAL, "a||b|", "|", "\\", "\\p", "\\\\n", "line1\nline2\r\nline3", "   spaces   ",
                "tab\there", "emoji 😀😀", "العربية", "x".repeat(2000)
        };
        boolean all = true;
        for (String s : samples) {
            Message in = Message.of(MessageType.CHAT, "User_1", "1234567890", s);
            String line = ProtocolParser.encode(in);
            Message out = ProtocolParser.decode(line);
            all &= out.type() == MessageType.CHAT && out.fieldCount() == 3 && out.field(2).equals(s)
                    && !line.contains("\n") && !line.contains("\r");
        }
        check("every sample survives encode -> decode unchanged and stays on one line", all);
        check("message with zero fields decodes with zero fields",
                ProtocolParser.decode("USER_LIST").fieldCount() == 0);
        check("one empty field is different from no field",
                ProtocolParser.decode("CHAT|").fieldCount() == 1 && ProtocolParser.decode("CHAT|").field(0).isEmpty());
        check("missing field returns empty string instead of failing", ProtocolParser.decode("CHAT|a").field(5).isEmpty());
        Message userList = ProtocolParser.decode(ProtocolParser.encode(Message.of(MessageType.USER_LIST, "a", "b", "c")));
        check("USER_LIST roundtrip", userList.fields().equals(List.of("a", "b", "c")));
        check("UTF-8 text survives a byte-level roundtrip",
                new String(SPECIAL.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).equals(SPECIAL));
    }

    private static void testValidation() throws Exception {
        String[] bad = {"", "FOO|x", "chat|x", "CHAT|bad\\x", "CHAT|trailing\\", "|", "\u0000"};
        boolean allRejected = true;
        for (String line : bad) {
            try {
                ProtocolParser.decode(line);
                allRejected = false;
                System.out.println("    accepted: " + line);
            } catch (ProtocolException expected) {
                // good
            }
        }
        check("malformed lines are rejected with ProtocolException", allRejected);
        boolean tooLong;
        try {
            ProtocolParser.readLine(new BufferedReader(new StringReader("A".repeat(ProtocolParser.MAX_LINE_LENGTH + 10) + "\n")));
            tooLong = false;
        } catch (IOException e) {
            tooLong = true;
        }
        check("over-long line is refused by readLine", tooLong);
        check("readLine handles CRLF",
                "CHAT|x".equals(ProtocolParser.readLine(new BufferedReader(new StringReader("CHAT|x\r\nPING\n")))));
        check("username: valid", ProtocolParser.validateUsername("Manas_01") == null);
        check("username: 3 characters ok", ProtocolParser.validateUsername("abc") == null);
        check("username: 16 characters ok", ProtocolParser.validateUsername("a".repeat(16)) == null);
        check("username: empty rejected", ProtocolParser.validateUsername("") != null);
        check("username: blank rejected", ProtocolParser.validateUsername("   ") != null);
        check("username: too short rejected", ProtocolParser.validateUsername("ab") != null);
        check("username: too long rejected", ProtocolParser.validateUsername("a".repeat(17)) != null);
        check("username: space rejected", ProtocolParser.validateUsername("two words") != null);
        check("username: punctuation rejected", ProtocolParser.validateUsername("bad-name") != null);
        check("username: path characters rejected", ProtocolParser.validateUsername("../etc") != null);
        check("sanitizeText removes control characters", ProtocolParser.sanitizeText(" a\tb\nc ").equals("a b c"));
    }

    private static void testNetworkUtils() {
        check("host: valid IPv4", NetworkUtils.validateHost("192.168.1.10") == null);
        check("host: hostname ok", NetworkUtils.validateHost("my-pc.local") == null);
        check("host: empty rejected", NetworkUtils.validateHost("  ") != null);
        check("host: 256 octet rejected", NetworkUtils.validateHost("192.168.1.256") != null);
        check("host: three octets rejected", NetworkUtils.validateHost("192.168.1") != null);
        check("host: junk rejected", NetworkUtils.validateHost("not a host!") != null);
        check("port: valid", NetworkUtils.parsePort("5000") == 5000);
        boolean bad = true;
        for (String p : new String[]{"", "abc", "0", "65536", "-1", "50 00"}) {
            try {
                NetworkUtils.parsePort(p);
                bad = false;
            } catch (IllegalArgumentException expected) {
                // good
            }
        }
        check("port: invalid values rejected", bad);
        check("local addresses always include loopback", NetworkUtils.getLocalIPv4Addresses().stream()
                .anyMatch(a -> a.ip().equals("127.0.0.1")));
    }

    private static void testHistory() throws Exception {
        long now = System.currentTimeMillis();
        ChatMessage a = ChatMessage.chat("Rahul", SPECIAL, now);
        ChatMessage b = ChatMessage.privateMessage("Rahul", "Manas", "secret: hi", now);
        ChatMessage c = ChatMessage.system("Rahul joined the chat.");
        for (ChatMessage m : List.of(a, b, c)) {
            ChatMessage back = ChatMessage.fromHistoryLine(m.toHistoryLine());
            check("history line roundtrip " + m.kind(), back != null && back.kind() == m.kind()
                    && back.text().equals(m.text()) && back.sender().equals(m.sender())
                    && back.recipient().equals(m.recipient()) && back.timestamp() / 1000 == m.timestamp() / 1000);
        }
        check("invalid history line is skipped", ChatMessage.fromHistoryLine("garbage") == null);
        FileManager.appendHistory("HistUser", a);
        FileManager.appendHistory("HistUser", b);
        List<ChatMessage> loaded = FileManager.loadHistory("HistUser", 100);
        check("both messages loaded in order", loaded.size() == 2 && loaded.get(0).text().equals(SPECIAL));
        FileManager.appendHistory("HistUser", c);
        check("appending does not overwrite existing history", FileManager.loadHistory("HistUser", 100).size() == 3);
        check("loadHistory honours the maximum", FileManager.loadHistory("HistUser", 2).size() == 2);
        check("history of different users is separate", FileManager.loadHistory("Other_User", 100).isEmpty());
        check("history file is inside data/history", FileManager.historyFile("HistUser").startsWith(
                FileManager.historyDir().toAbsolutePath().normalize()));
        boolean rejected = true;
        for (String evil : new String[]{"../evil", "..\\evil", "a/b", ""}) {
            try {
                FileManager.historyFile(evil);
                rejected = false;
            } catch (IOException expected) {
                // good
            }
        }
        check("path traversal usernames are rejected", rejected);
    }

    private static void testJoin() throws Exception {
        ChatServer server = startServer();
        try {
            int port = server.getPort();
            check("server is running on a real port", server.isRunning() && port > 0);

            RawClient a = new RawClient(port);
            a.send(Message.of(MessageType.JOIN, "Alice", "1"));
            check("JOIN_SUCCESS received", a.expect(MessageType.JOIN_SUCCESS, 2000) != null);
            Message list = a.expect(MessageType.USER_LIST, 2000);
            check("USER_LIST contains the new user", list != null && list.fields().equals(List.of("Alice")));
            check("server counts the user", waitFor(() -> server.getUserCount() == 1, 1000));

            RawClient dup = new RawClient(port);
            dup.send(Message.of(MessageType.JOIN, "alice", "1"));
            Message failed = dup.expect(MessageType.JOIN_FAILED, 2000);
            check("duplicate username rejected (case-insensitive)", failed != null && failed.field(0).equals("USERNAME_TAKEN"));
            check("rejected connection is closed by the server", waitFor(() -> dup.eof, 2000));

            String[] invalid = {"", "ab", "this_name_is_way_too_long", "bad name", "no-dash", "../x", "emoji😀"};
            boolean all = true;
            for (String name : invalid) {
                try (RawClient c = new RawClient(port)) {
                    c.send(Message.of(MessageType.JOIN, name, "1"));
                    Message f = c.expect(MessageType.JOIN_FAILED, 2000);
                    all &= f != null && f.field(0).equals("INVALID_USERNAME");
                }
            }
            check("invalid usernames rejected", all);

            try (RawClient c = new RawClient(port)) {
                c.send(Message.of(MessageType.CHAT, "hello before joining"));
                Message f = c.expect(MessageType.JOIN_FAILED, 2000);
                check("first message must be JOIN", f != null && f.field(0).equals("BAD_REQUEST"));
            }
            try (RawClient c = new RawClient(port)) {
                c.sendRaw("this is not protocol");
                check("garbage instead of JOIN is rejected", c.expect(MessageType.JOIN_FAILED, 2000) != null);
            }
            try (RawClient c = new RawClient(port)) {
                c.send(Message.of(MessageType.JOIN, "Zed_9", "99"));
                Message f = c.expect(MessageType.JOIN_FAILED, 2000);
                check("unsupported protocol version rejected", f != null && f.field(0).equals("VERSION"));
            }
            check("failed joins did not register users", server.getUserCount() == 1);
            a.close();
        } finally {
            server.stop();
        }
        check("server stopped", !server.isRunning());
    }

    private static void testGlobalChat() throws Exception {
        ChatServer server = startServer();
        try {
            int port = server.getPort();
            try (RawClient a = RawClient.join(port, "Alice"); RawClient b = RawClient.join(port, "Bob_2")) {
                a.drain();
                b.drain();
                a.send(Message.of(MessageType.CHAT, SPECIAL));
                Message atA = a.expect(MessageType.CHAT, 2000);
                Message atB = b.expect(MessageType.CHAT, 2000);
                check("sender receives its own message back", atA != null && atA.field(2).equals(SPECIAL));
                check("other user receives the message", atB != null && atB.field(2).equals(SPECIAL));
                check("message carries sender name", atB != null && atB.field(0).equals("Alice"));
                long ts = atB == null ? 0 : Long.parseLong(atB.field(1));
                check("message carries a current timestamp", Math.abs(System.currentTimeMillis() - ts) < 5000);

                a.drain();
                b.drain();
                a.send(Message.of(MessageType.CHAT, "   "));
                a.send(Message.of(MessageType.CHAT, ""));
                a.send(Message.of(MessageType.CHAT, "\t\n"));
                check("empty/blank messages are ignored", b.silent(MessageType.CHAT, 500) && a.silent(MessageType.CHAT, 100));

                a.send(Message.of(MessageType.CHAT, "x".repeat(2001)));
                check("2001-character message rejected with ERROR", a.expect(MessageType.ERROR, 2000) != null
                        && b.silent(MessageType.CHAT, 300));
                a.send(Message.of(MessageType.CHAT, "y".repeat(2000)));
                Message max = b.expect(MessageType.CHAT, 2000);
                check("2000-character message accepted", max != null && max.field(2).length() == 2000);

                a.send(Message.of(MessageType.CHAT, "line1\nline2"));
                Message nl = b.expect(MessageType.CHAT, 2000);
                check("embedded newline cannot break the protocol", nl != null && nl.field(2).equals("line1 line2"));
            }
        } finally {
            server.stop();
        }
    }

    private static void testPrivate() throws Exception {
        ChatServer server = startServer();
        try {
            int port = server.getPort();
            try (RawClient a = RawClient.join(port, "Alice"); RawClient b = RawClient.join(port, "Bob_2");
                 RawClient c = RawClient.join(port, "Carol")) {
                a.drain();
                b.drain();
                c.drain();
                a.send(Message.of(MessageType.PRIVATE, "bob_2", "Hey, are you available? | " + SPECIAL));
                Message atB = b.expect(MessageType.PRIVATE, 2000);
                Message atA = a.expect(MessageType.PRIVATE, 2000);
                check("recipient receives the private message", atB != null && atB.field(0).equals("Alice")
                        && atB.field(1).equals("Bob_2") && atB.field(3).endsWith(SPECIAL));
                check("sender gets a confirmation copy", atA != null && atA.field(0).equals("Alice"));
                check("third user does NOT receive it", c.silent(MessageType.PRIVATE, 500));
                check("private message is not broadcast as CHAT", b.silent(MessageType.CHAT, 100)
                        && c.silent(MessageType.CHAT, 100));
                a.send(Message.of(MessageType.PRIVATE, "Nobody", "hello?"));
                Message err = a.expect(MessageType.ERROR, 2000);
                check("unknown recipient -> ERROR to sender", err != null && err.field(0).contains("Nobody"));
                a.send(Message.of(MessageType.PRIVATE, "Alice", "me"));
                check("private message to yourself is refused", a.expect(MessageType.ERROR, 2000) != null);
                a.send(Message.of(MessageType.PRIVATE, "Bob_2", "   "));
                check("empty private message ignored", b.silent(MessageType.PRIVATE, 400));
            }
        } finally {
            server.stop();
        }
    }

    private static void testMalformed() throws Exception {
        ChatServer server = startServer();
        try {
            try (RawClient a = RawClient.join(server.getPort(), "Alice")) {
                a.drain();
                a.sendRaw("TOTAL_NONSENSE|x");
                check("unknown type -> ERROR, connection stays open", a.expect(MessageType.ERROR, 2000) != null && !a.eof);
                a.sendRaw("CHAT|bad\\qescape");
                check("bad escape -> ERROR", a.expect(MessageType.ERROR, 2000) != null);
                a.sendRaw("");
                check("empty line -> ERROR", a.expect(MessageType.ERROR, 2000) != null);
                a.send(Message.of(MessageType.USER_LIST, "hacker"));
                check("server-only message type from client -> ERROR", a.expect(MessageType.ERROR, 2000) != null);
                a.send(Message.of(MessageType.JOIN, "Other", "1"));
                check("second JOIN -> ERROR", a.expect(MessageType.ERROR, 2000) != null);
                a.send(Message.of(MessageType.PING));
                check("PING is answered with PONG", a.expect(MessageType.PONG, 2000) != null);
                a.send(Message.of(MessageType.CHAT, "still works"));
                check("connection still usable after errors", a.expect(MessageType.CHAT, 2000) != null);
                a.sendRaw("Z".repeat(ProtocolParser.MAX_LINE_LENGTH + 100));
                check("over-long line closes the connection", waitFor(() -> a.eof, 3000));
                check("user was removed after the connection was dropped", waitFor(() -> server.getUserCount() == 0, 2000));
            }
            try (RawClient b = RawClient.join(server.getPort(), "Bobby")) {
                for (int i = 0; i < 12; i++) {
                    b.sendRaw("garbage" + i);
                }
                check("too many malformed messages closes the connection", waitFor(() -> b.eof, 3000));
            }
        } finally {
            server.stop();
        }
    }

    private static void testDisconnects() throws Exception {
        ChatServer server = startServer();
        try {
            int port = server.getPort();
            try (RawClient a = RawClient.join(port, "Alice")) {
                a.drain();
                RawClient b = RawClient.join(port, "Bobby");
                Message joined = a.expect(MessageType.USER_JOINED, 2000);
                check("existing user is told about a new user", joined != null && joined.field(0).equals("Bobby"));
                Message list = b.expect(MessageType.USER_LIST, 2000);
                check("new user receives the full list", list != null && list.fields().equals(List.of("Alice", "Bobby")));
                check("server shows 2 users", server.getUserCount() == 2);

                b.send(Message.of(MessageType.DISCONNECT, "bye"));
                Message left = a.expect(MessageType.USER_LEFT, 2000);
                check("clean DISCONNECT -> USER_LEFT", left != null && left.field(0).equals("Bobby"));
                check("server count drops to 1", waitFor(() -> server.getUserCount() == 1, 2000));
                b.close();

                RawClient c = RawClient.join(port, "Carol");
                a.expect(MessageType.USER_JOINED, 2000);
                c.close(); // abrupt: socket closed without DISCONNECT
                Message left2 = a.expect(MessageType.USER_LEFT, 3000);
                check("abrupt disconnect -> USER_LEFT", left2 != null && left2.field(0).equals("Carol"));
                check("server count back to 1", waitFor(() -> server.getUserCount() == 1, 2000));

                RawClient again = RawClient.join(port, "Bobby");
                check("a freed username can be used again", again != null);
                again.close();
            }
        } finally {
            server.stop();
        }
    }

    private static void testConcurrency() throws Exception {
        ChatServer server = startServer();
        final int clients = 15;
        final int perClient = 6;
        List<RawClient> list = new ArrayList<>();
        try {
            int port = server.getPort();
            for (int i = 0; i < clients; i++) {
                list.add(RawClient.join(port, "user_" + i));
            }
            check("all clients are online", waitFor(() -> server.getUserCount() == clients, 3000));
            for (RawClient c : list) {
                c.drain();
            }
            CountDownLatch go = new CountDownLatch(1);
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                final int id = i;
                Thread t = new Thread(() -> {
                    try {
                        go.await();
                        for (int j = 0; j < perClient; j++) {
                            list.get(id).send(Message.of(MessageType.CHAT, "msg " + id + "-" + j));
                        }
                    } catch (Exception ignored) {
                        // reported through the counts below
                    }
                });
                t.start();
                threads.add(t);
            }
            go.countDown();
            for (Thread t : threads) {
                t.join();
            }
            List<List<String>> received = new ArrayList<>();
            boolean complete = true;
            for (RawClient c : list) {
                List<String> seq = new ArrayList<>();
                for (int k = 0; k < clients * perClient; k++) {
                    Message m = c.expect(MessageType.CHAT, 5000);
                    if (m == null) {
                        complete = false;
                        break;
                    }
                    seq.add(m.field(2));
                }
                received.add(seq);
            }
            check("every client received all " + clients * perClient + " messages exactly once", complete
                    && received.stream().allMatch(s -> s.size() == clients * perClient && s.stream().distinct().count() == s.size()));
            check("all clients saw the same order", received.stream().allMatch(s -> s.equals(received.get(0))));
            boolean perSenderOrder = true;
            for (int id = 0; id < clients; id++) {
                int last = -1;
                for (String s : received.get(0)) {
                    if (s.startsWith("msg " + id + "-")) {
                        int n = Integer.parseInt(s.substring(s.indexOf('-') + 1));
                        perSenderOrder &= n == last + 1;
                        last = n;
                    }
                }
            }
            check("each sender's messages stayed in order", perSenderOrder);
        } finally {
            list.forEach(RawClient::close);
            server.stop();
        }
    }

    private static void testConnectionLimit() throws Exception {
        ChatServer server = startServer();
        List<RawClient> idle = new ArrayList<>();
        try {
            for (int i = 0; i < ChatServer.MAX_CLIENTS; i++) {
                idle.add(new RawClient(server.getPort()));
            }
            Thread.sleep(300);
            try (RawClient extra = new RawClient(server.getPort())) {
                Message f = extra.expect(MessageType.JOIN_FAILED, 2000);
                check("connection beyond the limit gets SERVER_FULL", f != null && f.field(0).equals("SERVER_FULL"));
            }
        } finally {
            idle.forEach(RawClient::close);
            server.stop();
        }
    }

    private static void testShutdownAndRestart() throws Exception {
        ChatServer server = startServer();
        int port = server.getPort();
        RawClient a = RawClient.join(port, "Alice");
        RawClient b = RawClient.join(port, "Bobby");
        long t0 = System.currentTimeMillis();
        server.stop();
        long took = System.currentTimeMillis() - t0;
        check("stop() returns promptly (" + took + " ms)", took < 4000);
        check("clients receive DISCONNECT on shutdown", a.expect(MessageType.DISCONNECT, 1500) != null);
        check("client sockets are closed by the server", waitFor(() -> a.eof && b.eof, 2000));
        boolean refused;
        try (Socket s = new Socket("127.0.0.1", port)) {
            refused = false;
        } catch (IOException e) {
            refused = true;
        }
        check("port no longer accepts connections", refused);
        a.close();
        b.close();

        ChatServer again = new ChatServer(new ServerListener() {
        });
        again.setDiscoveryEnabled(false);
        again.start(port);
        try {
            try (RawClient c = RawClient.join(port, "Alice")) {
                check("server restarts on the same port and old usernames are free", c != null);
            }
        } finally {
            again.stop();
        }
        boolean twice = true;
        try {
            again.stop();
        } catch (Exception e) {
            twice = false;
        }
        check("stop() is idempotent", twice);
    }

    private static void testChatClient() throws Exception {
        ChatServer server = startServer();
        String port = Integer.toString(server.getPort());
        ChatClient alice = null;
        try (RawClient bob = RawClient.join(server.getPort(), "Bobby")) {
            Recorder ra = new Recorder();
            alice = new ChatClient(ra);
            check("invalid username is refused locally", alice.connect("127.0.0.1", port, "no") != null);
            check("invalid host is refused locally", alice.connect("999.1.1.1", port, "Alice") != null);
            check("invalid port is refused locally", alice.connect("127.0.0.1", "70000", "Alice") != null);
            check("valid input accepted", alice.connect("127.0.0.1", port, "Alice") == null);
            check("state reaches CONNECTED", waitFor(() -> ra.state == ConnectionState.CONNECTED, 3000));
            check("went through CONNECTING first", ra.states.get(0) == ConnectionState.CONNECTING);
            check("user list includes both users", waitFor(() -> ra.users.equals(List.of("Alice", "Bobby")), 2000));
            check("connection notice shown", ra.hasMessage(ChatMessage.Kind.SYSTEM, "Connected to"));
            Message joined = bob.expect(MessageType.USER_JOINED, 2000);
            check("other client saw the join", joined != null && joined.field(0).equals("Alice"));

            alice.submitInput(SPECIAL);
            check("own message echoed back from the server", waitFor(() -> ra.hasMessage(ChatMessage.Kind.CHAT, SPECIAL), 2000));
            Message atBob = bob.expect(MessageType.CHAT, 2000);
            check("other client received it intact", atBob != null && atBob.field(2).equals(SPECIAL));

            alice.submitInput("/msg Bobby psst, private | text");
            Message pm = bob.expect(MessageType.PRIVATE, 2000);
            check("/msg delivers a private message", pm != null && pm.field(3).equals("psst, private | text"));
            check("sender sees the private message", waitFor(() -> ra.hasMessage(ChatMessage.Kind.PRIVATE, "psst"), 2000));
            alice.submitInput("/msg Nobody hi");
            check("unknown recipient notice", waitFor(() -> ra.hasMessage(ChatMessage.Kind.SYSTEM, "not online"), 2000));
            alice.submitInput("/dance");
            check("invalid command notice", ra.hasMessage(ChatMessage.Kind.SYSTEM, "Invalid command"));
            alice.submitInput("/msg Bobby");
            check("usage notice for incomplete /msg", ra.hasMessage(ChatMessage.Kind.SYSTEM, "Usage"));
            alice.submitInput("/users");
            check("/users lists online users", ra.hasMessage(ChatMessage.Kind.SYSTEM, "Online (2)"));
            alice.submitInput("   ");
            alice.submitInput("//slash message");
            Message slash = bob.expect(MessageType.CHAT, 2000);
            check("// sends a leading slash as normal text and blank input is ignored",
                    slash != null && slash.field(2).equals("/slash message"));

            bob.send(Message.of(MessageType.DISCONNECT, "bye"));
            bob.close();
            check("USER_LEFT updates the list", waitFor(() -> ra.users.equals(List.of("Alice")), 2000));

            alice.disconnect();
            check("disconnect -> DISCONNECTED", ra.state == ConnectionState.DISCONNECTED);
            check("server no longer lists Alice", waitFor(() -> server.getUserCount() == 0, 2000));

            // history: a brand new client instance for the same user loads what was saved
            Recorder rb = new Recorder();
            ChatClient alice2 = new ChatClient(rb);
            alice2.connect("127.0.0.1", port, "alice");
            check("second session connects", waitFor(() -> rb.state == ConnectionState.CONNECTED, 3000));
            check("previous history loaded on start", rb.history.stream().anyMatch(m -> m.text().equals(SPECIAL))
                    && rb.history.stream().anyMatch(m -> m.kind() == ChatMessage.Kind.PRIVATE));
            check("history contains join/leave notices", rb.history.stream().anyMatch(m -> m.kind() == ChatMessage.Kind.SYSTEM));
            String file = Files.readString(FileManager.historyFile("alice"), StandardCharsets.UTF_8);
            check("history file is human-readable and timestamped", file.contains("] [CHAT] Alice: " + SPECIAL));
            check("history file sits in data/history", FileManager.historyFile("alice").getParent().endsWith("history"));
            alice2.shutdown();
        } finally {
            if (alice != null) {
                alice.shutdown();
            }
            server.stop();
        }
    }

    private static void testClientErrors() throws Exception {
        // nothing is listening on this port
        int freePort;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            freePort = s.getLocalPort();
        }
        Recorder r = new Recorder();
        ChatClient c = new ChatClient(r);
        c.connect("127.0.0.1", Integer.toString(freePort), "Alice");
        check("server unavailable -> failure reported", waitFor(() -> r.failure != null, 8000));
        check("state returns to DISCONNECTED", r.state == ConnectionState.DISCONNECTED);
        check("error text is helpful", r.failure != null && r.failure.toLowerCase().contains("refused"));
        c.submitInput("hello?");
        check("sending while disconnected gives a notice", r.hasMessage(ChatMessage.Kind.SYSTEM, "not connected"));
        c.shutdown();

        ChatServer server = startServer();
        try (RawClient holder = RawClient.join(server.getPort(), "Taken_1")) {
            Recorder r2 = new Recorder();
            ChatClient c2 = new ChatClient(r2);
            c2.connect("127.0.0.1", Integer.toString(server.getPort()), "taken_1");
            check("duplicate username -> failure reported to UI", waitFor(() -> r2.failure != null, 4000)
                    && r2.failure.contains("already in use"));
            check("state is DISCONNECTED after duplicate username", r2.state == ConnectionState.DISCONNECTED);
            c2.shutdown();
        } finally {
            server.stop();
        }
    }

    private static void testReconnect() throws Exception {
        ChatServer server = startServer();
        int port = server.getPort();
        Recorder r = new Recorder();
        ChatClient c = new ChatClient(r);
        try {
            c.connect("127.0.0.1", Integer.toString(port), "Rita_7");
            check("connected", waitFor(() -> r.state == ConnectionState.CONNECTED, 3000));
            server.stop();
            check("client notices the server shutdown and enters RECONNECTING",
                    waitFor(() -> r.state == ConnectionState.RECONNECTING, 4000));
            check("connection-lost notice shown", r.hasMessage(ChatMessage.Kind.SYSTEM, "Connection lost"));
            ChatServer again = new ChatServer(new ServerListener() {
            });
            again.setDiscoveryEnabled(false);
            again.start(port);
            try {
                check("client reconnects automatically after the server restarts",
                        waitFor(() -> r.state == ConnectionState.CONNECTED, 20000));
                check("user list restored", waitFor(() -> r.users.equals(List.of("Rita_7")), 2000));
                c.disconnect();
                check("manual disconnect stops everything", r.state == ConnectionState.DISCONNECTED);
                Thread.sleep(3000);
                check("no reconnect happens after a manual disconnect", r.state == ConnectionState.DISCONNECTED
                        && again.getUserCount() == 0);
                c.reconnect();
                check("Reconnect button logic reconnects with the previous settings",
                        waitFor(() -> r.state == ConnectionState.CONNECTED, 4000));
            } finally {
                c.shutdown();
                again.stop();
            }
        } finally {
            c.shutdown();
            server.stop();
        }
    }

    private static void testDiscovery() throws Exception {
        int udp = 45999;
        try (Discovery.Responder responder = new Discovery.Responder(udp, 5000, "test|server", () -> 3)) {
            responder.start();
            List<Discovery.Found> found = Discovery.scan(udp, 1500);
            check("scanner finds the responder", !found.isEmpty());
            check("reply carries TCP port, users and a sanitised name", !found.isEmpty() && found.get(0).port() == 5000
                    && found.get(0).users() == 3 && !found.get(0).name().contains("|"));
        }
        check("scan without any responder returns an empty list", Discovery.scan(udp, 400).isEmpty());
    }
}
