package vn.khoa.cinema.http;

import com.sun.net.httpserver.HttpExchange;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Tiện ích đọc request / ghi response HTTP. */
final class HttpUtil {
    static final String COOKIE = "CINEMA_TOKEN";
    private static final int MAX_BODY = 16 * 1024;

    private HttpUtil() {}

    /** Đọc tham số dạng application/x-www-form-urlencoded (body POST hoặc query GET). */
    static Map<String, String> params(HttpExchange ex) throws IOException {
        Map<String, String> result = new HashMap<>();
        parse(ex.getRequestURI().getRawQuery(), result);
        if ("POST".equals(ex.getRequestMethod())) {
            byte[] body = ex.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) throw new IOException("Request quá lớn.");
            parse(new String(body, StandardCharsets.UTF_8), result);
        }
        return result;
    }

    private static void parse(String raw, Map<String, String> into) {
        if (raw == null || raw.isEmpty()) return;
        for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            String key = URLDecoder.decode(i < 0 ? pair : pair.substring(0, i), StandardCharsets.UTF_8);
            String value = i < 0 ? "" : URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8);
            into.put(key, value);
        }
    }

    static String token(HttpExchange ex) {
        for (String header : ex.getRequestHeaders().getOrDefault("Cookie", List.of()))
            for (String part : header.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].equals(COOKIE) && !kv[1].isBlank()) return kv[1];
            }
        return null;
    }

    static void setToken(HttpExchange ex, String token) {
        String value =
                token == null
                        ? COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict"
                        : COOKIE + "=" + token + "; Path=/; Max-Age=28800; HttpOnly; SameSite=Strict";
        ex.getResponseHeaders().add("Set-Cookie", value);
    }

    static void json(HttpExchange ex, int status, Object body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", Json.write(body).getBytes(StandardCharsets.UTF_8));
    }

    static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }
}
