package com.wordshredder.guard;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Tiny HTTP helper (no libraries). Run it off the main thread. */
final class Net {
    private Net() {}

    private static HttpURLConnection open(String url, String token, String accept) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setUseCaches(false);
        c.setRequestProperty("Cache-Control", "no-cache");
        if (accept != null) c.setRequestProperty("Accept", accept);
        if (token != null && !token.isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        }
        return c;
    }

    /** GET as text. null = 404 (file not there). */
    static String get(String url, String token, String accept) throws IOException {
        HttpURLConnection c = open(url, token, accept);
        try {
            int code = c.getResponseCode();
            if (code == 404) return null;
            if (code >= 400) throw new IOException("HTTP " + code);
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    static int put(String url, String token, String jsonBody) throws IOException {
        HttpURLConnection c = open(url, token, "application/vnd.github+json");
        try {
            c.setRequestMethod("PUT");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            byte[] b = jsonBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream o = c.getOutputStream()) {
                o.write(b);
            }
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    static void download(String url, File to) throws IOException {
        download(url, to, null, null);
    }

    /** With a token: a file from the private repo (accept = the raw media type). */
    static void download(String url, File to, String token, String accept) throws IOException {
        HttpURLConnection c = open(url, token, accept);
        File tmp = new File(to.getPath() + ".part");
        try {
            if (c.getResponseCode() >= 400) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            if (!tmp.renameTo(to)) throw new IOException("rename");
        } finally {
            c.disconnect();
            if (tmp.exists()) tmp.delete();
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}
