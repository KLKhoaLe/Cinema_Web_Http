package vn.khoa.cinema.http;

import com.sun.net.httpserver.*;

import java.io.*;
import java.util.Map;

/**
 * Trả giao diện web (HTML/CSS/JS) cho trình duyệt.
 * Các file nằm trong classpath (src/main/resources/web) -> là mã nguồn giao diện,
 * KHÔNG phải file lưu trữ dữ liệu.
 */
final class StaticHandler implements HttpHandler {
    private static final Map<String, String> TYPES =
            Map.of(
                    "html", "text/html; charset=utf-8",
                    "css", "text/css; charset=utf-8",
                    "js", "text/javascript; charset=utf-8",
                    "svg", "image/svg+xml");

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        String name = path.substring(1);
        // Chỉ cho phép tên file đơn giản -> không thể đọc file ngoài thư mục web (path traversal).
        if (!name.matches("[a-z0-9-]+\\.(html|css|js|svg)")) {
            HttpUtil.send(ex, 404, "text/plain; charset=utf-8", "404 Not Found".getBytes());
            return;
        }
        try (InputStream in = StaticHandler.class.getResourceAsStream("/web/" + name)) {
            if (in == null) {
                HttpUtil.send(ex, 404, "text/plain; charset=utf-8", "404 Not Found".getBytes());
                return;
            }
            String ext = name.substring(name.lastIndexOf('.') + 1);
            HttpUtil.send(ex, 200, TYPES.get(ext), in.readAllBytes());
        }
    }
}
