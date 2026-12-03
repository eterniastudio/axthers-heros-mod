package mp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A local TCP relay that holds every chunk of the game's traffic, in both directions, for a one-way delay plus random
 * jitter before passing it on, in order (a later chunk is never released before an earlier one, as on a real TCP
 * link). The guest connects through it, so its own client and the server both see a laggy connection: round trip
 * about twice the one-way delay.
 */
final class LagProxy {
    private final int listenPort, targetPort, delayMs, jitterMs;
    private final Random random = new Random(7);

    LagProxy(int listenPort, int targetPort, int delayMs, int jitterMs) {
        this.listenPort = listenPort;
        this.targetPort = targetPort;
        this.delayMs = delayMs;
        this.jitterMs = jitterMs;
    }

    void start() throws IOException {
        ServerSocket server = new ServerSocket(listenPort, 4, InetAddress.getByName("127.0.0.1"));
        Thread accept = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket client = server.accept();
                    Socket upstream = new Socket(InetAddress.getByName("127.0.0.1"), targetPort);
                    client.setTcpNoDelay(true);
                    upstream.setTcpNoDelay(true);
                    pipe(client, upstream, "up");
                    pipe(upstream, client, "down");
                } catch (IOException e) {
                    return;
                }
            }
        }, "lag-proxy-accept");
        accept.setDaemon(true);
        accept.start();
        System.out.println("MP_LAG relay on " + listenPort + " -> " + targetPort + ": " + delayMs + " ms one way, +-" + jitterMs + " ms jitter");
    }

    private record Chunk(long releaseAt, byte[] data) {}

    private void pipe(Socket from, Socket to, String name) {
        LinkedBlockingQueue<Chunk> queue = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            long last = 0;
            byte[] buffer = new byte[16384];
            try (InputStream in = from.getInputStream()) {
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    long jitter = jitterMs == 0 ? 0 : (long) ((random.nextDouble() * 2 - 1) * jitterMs);
                    long release = Math.max(last, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMs + jitter));
                    last = release;
                    queue.put(new Chunk(release, Arrays.copyOf(buffer, n)));
                }
            } catch (IOException | InterruptedException ignored) {
            }
            queue.add(new Chunk(0, null));
        }, "lag-proxy-read-" + name);
        Thread writer = new Thread(() -> {
            try (OutputStream out = to.getOutputStream()) {
                while (true) {
                    Chunk c = queue.take();
                    if (c.data() == null) break;
                    long wait = c.releaseAt() - System.nanoTime();
                    if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait);
                    out.write(c.data());
                    out.flush();
                }
            } catch (IOException | InterruptedException ignored) {
            }
            try {
                to.close();
                from.close();
            } catch (IOException ignored) {
            }
        }, "lag-proxy-write-" + name);
        reader.setDaemon(true);
        writer.setDaemon(true);
        reader.start();
        writer.start();
    }
}
