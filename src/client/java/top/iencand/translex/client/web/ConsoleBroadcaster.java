package top.iencand.translex.client.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import com.google.gson.Gson;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSE 日志广播器，基于 JDK {@link OutputStream}（无外部依赖）。
 *
 * <p>每个 SSE 客户端持有一个 {@link OutputStream} 引用，
 * {@link #broadcast(String, String)} 向所有已连接前端推送 JSON 日志行。</p>
 */
public class ConsoleBroadcaster {

    private static final Logger LOGGER = LoggerFactory.getLogger("TranslexConsole");
    private static final DateTimeFormatter TF = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_HISTORY = 1000;

    private static final Gson GSON = new Gson();
    private static final byte[] HEARTBEAT = ":\n\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] STOP = new byte[0];
    private static final Map<OutputStream, Client> clients = new ConcurrentHashMap<>();
    private static final Deque<byte[]> history = new ArrayDeque<>();

    private ConsoleBroadcaster() {}

    /** The HTTP handler owns all writes, including history and heartbeats. */
    static void serve(OutputStream out) {
        Client client = subscribe(out);
        if (client != null) client.run();
    }

    public static void addClient(OutputStream out) {
        Client client = subscribe(out);
        if (client != null) Thread.ofVirtual().name("Translex-Console").start(client);
    }

    private static Client subscribe(OutputStream out) {
        Client client = new Client(out);
        synchronized (history) {
            if (clients.putIfAbsent(out, client) != null) return null;
            client.pending.addAll(history);
        }
        broadcast("INFO", "Frontend connected (" + clients.size() + " active)");
        return client;
    }

    public static void removeClient(OutputStream out) {
        Client client = clients.remove(out);
        if (client != null) {
            client.pending.clear();
            client.pending.offer(STOP);
        }
    }

    static void disconnectAll() {
        clients.keySet().forEach(ConsoleBroadcaster::removeClient);
    }

    public static void broadcast(String level, String message) {
        if ("DEBUG".equalsIgnoreCase(level) && !WebDebugMode.isEnabled()) return;
        LogLine event = new LogLine(LocalTime.now().format(TF), level.toUpperCase(java.util.Locale.ROOT), message);
        byte[] line = ("data: " + GSON.toJson(event) + "\n\n").getBytes(StandardCharsets.UTF_8);
        synchronized (history) {
            history.addLast(line);
            if (history.size() > MAX_HISTORY) history.removeFirst();
            for (Client client : clients.values()) {
                // Bound backpressure to this subscriber. Never block a game thread on network I/O.
                if (!client.pending.offer(line)) {
                    client.pending.poll();
                    client.pending.offer(line);
                }
            }
        }
    }

    private static final class Client implements Runnable {
        private final OutputStream out;
        private final ArrayBlockingQueue<byte[]> pending = new ArrayBlockingQueue<>(MAX_HISTORY + 1);

        private Client(OutputStream out) { this.out = out; }

        @Override public void run() {
            try {
                while (clients.get(out) == this) {
                    byte[] next = pending.poll(30, TimeUnit.SECONDS);
                    if (next == STOP || clients.get(out) != this) break;
                    out.write(next == null ? HEARTBEAT : next);
                    out.flush();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException disconnected) {
                LOGGER.debug("Console connection closed");
            } finally {
                clients.remove(out, this);
            }
        }
    }

    public static int getClientCount() {
        return clients.size();
    }

    /** 当前历史日志条数，供状态页和纯 JVM 测试使用。 */
    public static int getHistorySize() {
        synchronized (history) {
            return history.size();
        }
    }

    /** 清空历史日志；仅供测试或未来 WebUI 清理功能使用。 */
    public static void clearHistory() {
        synchronized (history) {
            history.clear();
        }
    }

    private record LogLine(String timestamp, String level, String message) {
    }
}
