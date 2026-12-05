package com.luke.fireremote;

import android.hardware.input.InputManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Runs ON the Fire Stick (started via app_process from an ADB shell).
 *
 * Args: [token]
 *  - Reads key codes from stdin (the ADB stream), one per line.
 *  - Also listens on a direct TCP port so the phone can skip the ADB relay.
 *    The phone must send the token as its first line; anything else is dropped.
 *    A line "P" is answered with "P" so the phone can measure round-trip time.
 * The process exits when the ADB stream closes, which also closes the port.
 */
public final class Injector {
    private static Object im;
    private static Method inject;

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        im = InputManager.class.getDeclaredMethod("getInstance").invoke(null);
        inject = InputManager.class.getMethod("injectInputEvent", InputEvent.class, int.class);

        String token = args.length > 0 ? args[0] : null;
        int port = -1;
        if (token != null) {
            for (int p = 5557; p < 5567 && port < 0; p++) {
                try {
                    ServerSocket server = new ServerSocket(p);
                    port = p;
                    startServer(server, token);
                } catch (Exception ignored) {
                    // port taken (e.g. by an older copy still shutting down) - try the next
                }
            }
        }

        System.out.println(port > 0 ? "READY " + port : "READY");
        System.out.flush();

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = in.readLine()) != null) {
            press(line.trim());
        }
        System.exit(0);
    }

    private static void startServer(final ServerSocket server, final String token) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (true) {
                    try {
                        final Socket s = server.accept();
                        s.setTcpNoDelay(true);
                        Thread c = new Thread(new Runnable() {
                            public void run() { handle(s, token); }
                        });
                        c.setDaemon(true);
                        c.start();
                    } catch (Exception e) {
                        return;
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void handle(Socket s, String token) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
            OutputStream out = s.getOutputStream();
            if (!token.equals(r.readLine())) { s.close(); return; }
            out.write("OK\n".getBytes()); out.flush();
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.equals("P")) { out.write("P\n".getBytes()); out.flush(); continue; }
                press(line);
            }
        } catch (Exception ignored) {
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private static synchronized void press(String line) {
        if (line.isEmpty()) return;
        int code;
        try { code = Integer.parseInt(line); } catch (NumberFormatException e) { return; }
        try {
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
            inject.invoke(im, down, 0); // 0 = async: don't wait for the UI
            inject.invoke(im, up, 0);
        } catch (Exception ignored) {}
    }
}
