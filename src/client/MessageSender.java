package client;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;

/**
 * Background task that writes queued protocol lines to the server, so callers
 * (including the Swing thread) never block on the network.
 */
final class MessageSender implements Runnable {

    /** Queue marker: flush everything before it, then close the connection. */
    static final String CLOSE_MARKER = "\u0000";

    private final BufferedWriter out;
    private final BlockingQueue<String> queue;
    private final Runnable onClose;
    private final Consumer<String> onFailure;

    MessageSender(BufferedWriter out, BlockingQueue<String> queue, Runnable onClose, Consumer<String> onFailure) {
        this.out = out;
        this.queue = queue;
        this.onClose = onClose;
        this.onFailure = onFailure;
    }

    @Override
    public void run() {
        try {
            while (true) {
                String line = queue.take();
                if (CLOSE_MARKER.equals(line)) {
                    onClose.run();
                    return;
                }
                out.write(line);
                out.write('\n');
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            onFailure.accept(e.getMessage() == null ? "network error" : e.getMessage());
        }
    }
}
