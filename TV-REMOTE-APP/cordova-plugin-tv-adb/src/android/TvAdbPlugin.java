package com.local.tvadb;

import android.util.Log;
import org.apache.cordova.CallbackContext;
import org.apache.cordova.CordovaPlugin;
import org.json.JSONArray;
import org.json.JSONException;

import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TvAdbPlugin extends CordovaPlugin {

    private static final String TAG = "TvAdb";

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;
    private static final int A_AUTH = 0x48545541;

    private static final int MAXDATA = 4096;
    private static final int VERSION = 0x01000000;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private AdbCrypto crypto;

    @Override
    protected void pluginInitialize() {
        crypto = new AdbCrypto();
        Log.d(TAG, "AdbCrypto initialized");
    }

    @Override
    public boolean execute(String action, JSONArray args, CallbackContext cb) throws JSONException {
        if (!"shell".equals(action)) return false;

        final String host = args.getString(0);
        final int port    = args.getInt(1);
        final String cmd  = args.getString(2);

        bg.execute(() -> {
            String result = shell(host, port, cmd);
            if ("OK".equals(result)) cb.success("OK");
            else                     cb.error(result);
        });
        return true;
    }

    private String shell(String host, int port, String command) {
        Socket sock = null;
        boolean opened = false;
        String stage = "connect";
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(host, port), 10000);
            sock.setSoTimeout(10000);
            DataInputStream in = new DataInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();

            stage = "sent CNXN";
            Log.d(TAG, "CNXN -> " + host + ":" + port);
            sendPacket(out, A_CNXN, VERSION, MAXDATA,
                    "host::features=shell_v2,cmd\0".getBytes(StandardCharsets.UTF_8));

            boolean sentSignature = false;
            while (true) {
                byte[] hdr = new byte[24];
                in.readFully(hdr);
                int cmd    = leInt(hdr, 0);
                int arg0   = leInt(hdr, 4);
                int length = leInt(hdr, 12);
                byte[] payload = new byte[length];
                if (length > 0) in.readFully(payload);

                Log.d(TAG, "recv cmd=0x" + Integer.toHexString(cmd) +
                          " arg0=" + arg0 + " len=" + length);

                if (cmd == A_AUTH && arg0 == 1) {
                    if (!sentSignature) {
                        // First token: sign it (works if the TV already trusts our key)
                        sendPacket(out, A_AUTH, 2, 0, crypto.sign(payload));
                        sentSignature = true;
                        stage = "sent signature";
                        Log.d(TAG, "AUTH SIGNATURE sent");
                    } else {
                        // TV rejected signature: send public key -> TV shows the Allow dialog
                        sendPacket(out, A_AUTH, 3, 0, crypto.getPublicKeyBlob());
                        Log.d(TAG, "AUTH PUBKEY sent, waiting for user to accept on TV");
                        stage = "sent pubkey (TV closed after key; accept prompt faster?)";
                        sock.setSoTimeout(60000);
                    }
                } else if (cmd == A_CNXN) {
                    Log.d(TAG, "CNXN received, handshake done");
                    break;
                }
            }

            opened = true;
            stage = "sent shell command";
            Log.d(TAG, "OPEN shell: " + command);
            sendPacket(out, A_OPEN, 1, 0,
                    ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8));

            sock.setSoTimeout(3000);
            while (true) {
                byte[] hdr = new byte[24];
                in.readFully(hdr);
                int cmd    = leInt(hdr, 0);
                int length = leInt(hdr, 12);
                if (length > 0) {
                    byte[] payload = new byte[length];
                    in.readFully(payload);
                }
                if (cmd == A_CLSE) {
                    Log.d(TAG, "CLSE received, done");
                    break;
                }
            }
            return "OK";
        } catch (java.net.SocketTimeoutException e) {
            Log.e(TAG, "TIMEOUT", e);
            return opened ? "OK" : "TIMEOUT_AUTH (accept the prompt on the TV, tick Always allow)";
        } catch (java.net.ConnectException e) {
            Log.e(TAG, "CONNECT_REFUSED", e);
            return "CONNECT_REFUSED";
        } catch (java.io.EOFException e) {
            Log.e(TAG, "EOF during handshake", e);
            return "EOF after: " + stage;
        } catch (Exception e) {
            Log.e(TAG, "ERROR", e);
            return "ERROR: " + e.getClass().getSimpleName() + " " + e.getMessage();
        } finally {
            try { if (sock != null) sock.close(); } catch (Exception ignored) { }
        }
    }

    private static int leInt(byte[] b, int off) {
        return ByteBuffer.wrap(b, off, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static void sendPacket(OutputStream out, int cmd, int arg0, int arg1, byte[] payload)
            throws java.io.IOException {
        ByteBuffer hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(cmd);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(payload.length);
        int sum = 0;
        for (byte b : payload) sum += (b & 0xFF);
        hdr.putInt(sum);
        hdr.putInt(cmd ^ 0xFFFFFFFF);
        out.write(hdr.array());
        out.write(payload);
        out.flush();
    }
}