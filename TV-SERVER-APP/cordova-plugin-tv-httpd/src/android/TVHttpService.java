package com.local.tvserver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.webkit.MimeTypeMap;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

public class TVHttpService extends Service {

    private static final int PORT = 8080;

    // Shared secret. Must match the "Token" typed into the phone app.
    // Same value is the default in the phone app (www/js/app.js).
    private static final String TOKEN = "4119961e";

    private static final long MAX_UPLOAD = 2000L * 1024 * 1024; // 2 GB
    private static final int MAX_TEXT = 64 * 1024;
    private static final int KEEP_FILES = 20; // oldest received files are deleted beyond this

    private static final String CHANNEL_ID = "tvhttpd";
    private static final int NOTIF_ID = 1;

    private volatile boolean running = false;
    private ServerSocket server;

    private static class Reply {
        final int status;
        final String body;
        Reply(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundCompat();
        if (!running) {
            running = true;
            startServer();
        }
        return START_STICKY;
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "TV HTTP Server", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }

        Intent ni = new Intent(this, TVHttpService.class);
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getService(this, 0, ni, piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setContentTitle("TV HTTP Server")
         .setContentText("Running on port " + PORT)
         .setSmallIcon(android.R.drawable.stat_notify_sync)
         .setContentIntent(pi)
         .setOngoing(true);

        try {
            startForeground(NOTIF_ID, b.build());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- server

    private void startServer() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    server = new ServerSocket();
                    server.setReuseAddress(true);
                    server.bind(new InetSocketAddress(PORT));
                    while (running) {
                        final Socket client = server.accept();
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                handle(client);
                            }
                        }).start();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    running = false;
                    try {
                        if (server != null) server.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }).start();
    }

    // ---------------------------------------------------------------- request handling

    private void handle(Socket client) {
        try {
            client.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(client.getInputStream(), 65536);
            String requestLine = readLine(in);
            if (requestLine == null) return;

            long contentLength = 0;
            int count = 0;
            String h;
            while ((h = readLine(in)) != null && h.length() > 0 && count++ < 64) {
                int c = h.indexOf(':');
                if (c > 0 && h.substring(0, c).trim().equalsIgnoreCase("content-length")) {
                    try {
                        contentLength = Long.parseLong(h.substring(c + 1).trim());
                    } catch (NumberFormatException e) {
                        contentLength = -1;
                    }
                }
            }

            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "";
            String target = parts.length > 1 ? parts[1] : "";
            int q = target.indexOf('?');
            String path = q < 0 ? target : target.substring(0, q);

            Reply r = route(client, in, method, path, target, contentLength);
            respond(client, r.status, r.body);
        } catch (Exception e) {
            // timeout or I/O error: drop the connection
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }

    private Reply route(Socket client, InputStream in, String method, String path,
                        String target, long contentLength) throws IOException {
        if ("OPTIONS".equals(method)) return new Reply(200, "OK");
        if ("/ping".equals(path)) return new Reply(200, "TVSERVER");

        if (!TOKEN.equals(param(target, "token"))) return new Reply(403, "FORBIDDEN");

        if ("/key".equals(path)) {
            String code = param(target, "code");
            if (code == null || !code.matches("[0-9]{1,3}")) return new Reply(400, "BAD CODE");
            return sendKey(code) ? new Reply(200, "OK") : new Reply(500, "NO ROOT");
        }

        if ("/open".equals(path)) {
            return openUrl(param(target, "url"));
        }

        if ("/ime".equals(path)) {
            String action = param(target, "action");
            if (action == null || !action.matches("ready|backspace|enter|clear")) {
                return new Reply(400, "BAD ACTION");
            }
            return imeReply(TVIme.perform(action, null));
        }

        if ("/text".equals(path)) {
            if (!"POST".equals(method)) return new Reply(405, "USE POST");
            if (contentLength < 0 || contentLength > MAX_TEXT) return new Reply(413, "TOO BIG");
            byte[] buf = new byte[(int) contentLength];
            readFully(in, buf);
            return imeReply(TVIme.perform("text", new String(buf, "UTF-8")));
        }

        if ("/upload".equals(path)) {
            if (!"POST".equals(method)) return new Reply(405, "USE POST");
            client.setSoTimeout(20000);
            return receiveFile(in, contentLength, param(target, "name"), "1".equals(param(target, "open")));
        }

        return new Reply(404, "NOT FOUND");
    }

    // ---------------------------------------------------------------- features

    private boolean sendKey(String code) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "input keyevent " + code});
            int rc = p.waitFor();
            p.destroy();
            return rc == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private Reply openUrl(String url) {
        if (url == null || url.length() > 2000) return new Reply(400, "BAD URL");
        String lower = url.toLowerCase(Locale.US);
        if (!(lower.startsWith("http://") || lower.startsWith("https://"))) {
            return new Reply(400, "BAD URL");
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return new Reply(200, "OK");
        } catch (ActivityNotFoundException e) {
            return new Reply(501, "NO APP");
        } catch (Exception e) {
            return new Reply(500, "ERROR");
        }
    }

    private Reply imeReply(int code) {
        switch (code) {
            case TVIme.OK:
                return new Reply(200, "OK");
            case TVIme.NO_IME:
                return new Reply(412, "NO IME");
            case TVIme.NO_FIELD:
                return new Reply(409, "NO FIELD");
            default:
                return new Reply(500, "ERROR");
        }
    }

    private Reply receiveFile(InputStream in, long length, String name, boolean open) throws IOException {
        if (length <= 0) return new Reply(400, "NO LENGTH");
        if (length > MAX_UPLOAD) return new Reply(413, "TOO BIG");

        File base = getExternalFilesDir(null);
        if (base == null) return new Reply(507, "NO STORAGE");
        File dir = new File(base, "received");
        dir.mkdirs();
        if (dir.getUsableSpace() < length + 50L * 1024 * 1024) return new Reply(507, "NO SPACE");

        String safe = name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        while (safe.startsWith(".")) safe = safe.substring(1);
        if (safe.length() > 80) safe = safe.substring(safe.length() - 80);
        if (safe.length() == 0) safe = "file";
        File out = new File(dir, System.currentTimeMillis() + "_" + safe);

        boolean ok = false;
        FileOutputStream fos = new FileOutputStream(out);
        try {
            byte[] buf = new byte[65536];
            long left = length;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new IOException("short upload");
                fos.write(buf, 0, n);
                left -= n;
            }
            ok = true;
        } finally {
            try {
                fos.close();
            } catch (IOException ignored) {
            }
            if (!ok) out.delete();
        }

        cleanup(dir);

        if (open) {
            String ext = MimeTypeMap.getFileExtensionFromUrl(out.getName());
            String mime = ext == null ? null
                    : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.US));
            if (mime == null) mime = "*/*";
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.fromFile(out), mime);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (ActivityNotFoundException e) {
                return new Reply(501, "SAVED NO APP");
            } catch (Exception e) {
                return new Reply(500, "SAVED OPEN FAILED");
            }
        }
        return new Reply(200, "OK");
    }

    private void cleanup(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= KEEP_FILES) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                long x = a.lastModified(), y = b.lastModified();
                return x < y ? -1 : (x > y ? 1 : 0);
            }
        });
        for (int i = 0; i < files.length - KEEP_FILES; i++) files[i].delete();
    }

    // ---------------------------------------------------------------- helpers

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return sb.toString();
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new IOException("line too long");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new IOException("short body");
            off += n;
        }
    }

    private static String param(String target, String name) {
        int q = target.indexOf('?');
        if (q < 0) return null;
        String[] pairs = target.substring(q + 1).split("&");
        for (int i = 0; i < pairs.length; i++) {
            int eq = pairs[i].indexOf('=');
            if (eq > 0 && pairs[i].substring(0, eq).equals(name)) {
                try {
                    return URLDecoder.decode(pairs[i].substring(eq + 1), "UTF-8");
                } catch (Exception e) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String reason(int status) {
        switch (status) {
            case 200: return "OK";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 412: return "Precondition Failed";
            case 413: return "Payload Too Large";
            case 501: return "Not Implemented";
            case 507: return "Insufficient Storage";
            default: return "Internal Server Error";
        }
    }

    private static void respond(Socket client, int status, String body) throws IOException {
        byte[] payload = body.getBytes("UTF-8");
        String head = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + payload.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = client.getOutputStream();
        out.write(head.getBytes("UTF-8"));
        out.write(payload);
        out.flush();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}