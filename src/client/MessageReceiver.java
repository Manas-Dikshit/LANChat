package client;

import common.Message;
import common.ProtocolException;
import common.ProtocolParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.function.Consumer;

/** Background task that reads protocol lines from the server and dispatches decoded messages. */
final class MessageReceiver implements Runnable {

    private static final int MAX_MALFORMED = 10;

    private final BufferedReader in;
    private final Consumer<Message> onMessage;
    private final Consumer<String> onFailure;

    MessageReceiver(BufferedReader in, Consumer<Message> onMessage, Consumer<String> onFailure) {
        this.in = in;
        this.onMessage = onMessage;
        this.onFailure = onFailure;
    }

    @Override
    public void run() {
        int malformed = 0;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                String line = ProtocolParser.readLine(in);
                if (line == null) {
                    onFailure.accept("the server closed the connection");
                    return;
                }
                try {
                    onMessage.accept(ProtocolParser.decode(line));
                } catch (ProtocolException e) {
                    if (++malformed >= MAX_MALFORMED) {
                        onFailure.accept("the server sent too many malformed messages");
                        return;
                    }
                } catch (RuntimeException e) {
                    // a bug in a message handler must not kill the connection
                    System.err.println("Error while handling a message: " + e);
                }
            }
        } catch (SocketTimeoutException e) {
            onFailure.accept("no response from the server (timed out)");
        } catch (IOException e) {
            onFailure.accept(e.getMessage() == null ? "network error" : e.getMessage());
        }
    }
}
