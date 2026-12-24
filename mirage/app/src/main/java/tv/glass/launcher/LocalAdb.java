package tv.glass.launcher;

import android.content.Context;
import dadb.AdbConnection;
import dadb.AdbKeyPair;
import dadb.AdbShellResponse;
import dadb.AdbShellStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The phone remote's own connection to the TV's authorized local ADB.
 *
 * <p>It stays open for as long as the remote is on, usually with nothing to
 * say. {@code Dadb} puts its one timeout on every read, so its connections end
 * after that long without traffic, and the key injector with them. Here the
 * timeout covers signing in, which may wait for the prompt on the TV, and each
 * command; an idle connection has none.
 */
final class LocalAdb implements AutoCloseable {
    private static final int COMMAND_TIMEOUT_MS = 45_000;
    private static final ScheduledThreadPoolExecutor TIMEOUTS = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "local-adb-timeout");
        t.setDaemon(true);
        return t;
    });
    static {
        TIMEOUTS.setKeepAliveTime(10, TimeUnit.SECONDS);
        TIMEOUTS.allowCoreThreadTimeOut(true);
        TIMEOUTS.setRemoveOnCancelPolicy(true);
    }

    private final Socket socket;
    private final AdbConnection connection;

    private LocalAdb(Socket socket, AdbConnection connection) { this.socket = socket; this.connection = connection; }

    static LocalAdb connect(Context context) throws IOException {
        AdbKeyPair key = GoogleTvSetup.keyPair(context);
        Socket socket = new Socket();
        try {
            socket.setSoTimeout(GoogleTvSetup.AUTH_TIMEOUT_MS);
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(GoogleTvSetup.LOCAL_ADB_HOST, GoogleTvSetup.LOCAL_ADB_PORT),
                    GoogleTvSetup.CONNECT_TIMEOUT_MS);
            AdbConnection connection = AdbConnection.Companion.connect(socket, key);
            socket.setSoTimeout(0);
            return new LocalAdb(socket, connection);
        } catch (IOException | RuntimeException e) {
            try { socket.close(); } catch (IOException ignored) { }
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    AdbShellStream openShell(String command) throws IOException {
        return new AdbShellStream(connection.open("shell,v2,raw:" + command));
    }

    /** Runs one command. If the TV never answers, the connection is given up. */
    AdbShellResponse shell(String command) throws IOException {
        Future<?> timeout = TIMEOUTS.schedule(this::close, COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        try (AdbShellStream stream = openShell(command)) {
            return stream.readAll();
        } finally {
            timeout.cancel(false);
        }
    }

    @Override public void close() {
        // The socket first: closing streams politely can wait for the other end.
        try { socket.close(); } catch (IOException ignored) { }
        try { connection.close(); } catch (Exception ignored) { }
    }
}
