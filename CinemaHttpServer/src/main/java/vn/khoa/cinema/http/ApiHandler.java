package vn.khoa.cinema.http;

import com.sun.net.httpserver.*;

import vn.khoa.cinema.common.CinemaException;
import vn.khoa.cinema.common.Models.*;

import java.io.IOException;
import java.rmi.RemoteException;
import java.util.*;

/**
 * Nhận HTTP request từ trình duyệt -> gọi RMI -> trả JSON.
 * KHÔNG có nghiệp vụ, KHÔNG đọc/ghi file: mọi thứ do RMI server xử lý.
 * Token phiên của RMI server được giữ trong cookie HttpOnly của trình duyệt,
 * nên HTTP server không phải lưu trạng thái gì.
 */
final class ApiHandler implements HttpHandler {
    private final RmiGateway rmi;

    ApiHandler(RmiGateway rmi) {
        this.rmi = rmi;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String route = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
        try {
            if (ex.getRequestMethod().equals("POST") && !sameOrigin(ex)) {
                HttpUtil.json(ex, 403, error("FORBIDDEN", "Request không hợp lệ."));
                return;
            }
            Map<String, String> p = HttpUtil.params(ex);
            String token = HttpUtil.token(ex);
            System.out.printf("[HTTP] %-22s <- %s%n", route, ex.getRemoteAddress().getAddress().getHostAddress());
            Object result =
                    switch (route) {
                        case "GET /api/status" -> {
                            String version = rmi.call(s -> s.ping());
                            yield Json.obj("http", "ok", "rmi", version, "rmiHost", rmi.host());
                        }
                        case "POST /api/login" -> {
                            Session s = rmi.call(r -> r.login(p.get("username"), p.get("password")));
                            HttpUtil.setToken(ex, s.token());
                            yield Json.session(s);
                        }
                        case "POST /api/register" -> {
                            Session s = rmi.call(r -> r.register(p.get("username"), p.get("displayName"), p.get("password")));
                            HttpUtil.setToken(ex, s.token());
                            yield Json.session(s);
                        }
                        case "POST /api/logout" -> {
                            if (token != null) rmi.call(r -> { r.logout(token); return null; });
                            HttpUtil.setToken(ex, null);
                            yield Json.obj("ok", true);
                        }
                        case "GET /api/me" -> Json.session(rmi.call(r -> r.session(token)));
                        case "GET /api/catalog" -> {
                            List<Movie> movies = rmi.call(r -> r.movies(token));
                            List<Showtime> shows = rmi.call(r -> r.showtimes(token));
                            yield Json.obj(
                                    "movies", movies.stream().map(Json::movie).toList(),
                                    "showtimes", shows.stream().map(Json::show).toList());
                        }
                        case "GET /api/seatmap" ->
                                Json.seatMap(rmi.call(r -> r.seatMap(token, p.get("showtimeId"))));
                        case "POST /api/book" -> {
                            List<String> seats =
                                    Arrays.stream(p.getOrDefault("seats", "").split(","))
                                            .map(String::trim).filter(x -> !x.isEmpty()).toList();
                            yield Json.booking(rmi.call(r -> r.book(token, p.get("showtimeId"), seats, p.get("requestId"))));
                        }
                        case "GET /api/bookings" ->
                                rmi.call(r -> r.myBookings(token)).stream().map(Json::booking).toList();
                        case "POST /api/cancel" ->
                                Json.booking(rmi.call(r -> r.cancel(token, p.get("bookingId"))));
                        default -> null;
                    };
            if (result == null && !route.equals("POST /api/logout"))
                HttpUtil.json(ex, 404, error("NOT_FOUND", "Không có API " + route));
            else HttpUtil.json(ex, 200, result);
        } catch (CinemaException e) {
            int status = e.code().equals("AUTH") ? 401 : e.code().equals("SEAT_TAKEN") ? 409 : 400;
            if (status == 401) HttpUtil.setToken(ex, null);
            HttpUtil.json(ex, status, error(e.code(), e.getMessage()));
        } catch (RemoteException e) {
            System.out.println("[HTTP] Lỗi RMI: " + e.getMessage());
            HttpUtil.json(ex, 503, error("RMI_DOWN", "Không kết nối được RMI server. Vui lòng thử lại sau."));
        } catch (Exception e) {
            e.printStackTrace();
            HttpUtil.json(ex, 500, error("SERVER", "Lỗi HTTP server: " + e.getMessage()));
        }
    }

    /** Chặn trang web lạ gửi POST thay người dùng (CSRF). */
    private static boolean sameOrigin(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        String host = ex.getRequestHeaders().getFirst("Host");
        return origin == null || host == null || origin.equals("http://" + host);
    }

    private static Object error(String code, String message) {
        return Json.obj("error", Json.obj("code", code, "message", message));
    }
}
