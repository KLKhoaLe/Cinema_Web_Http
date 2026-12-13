package vn.khoa.cinema.http;

import com.sun.net.httpserver.*;

import vn.khoa.cinema.common.CinemaException;
import vn.khoa.cinema.common.Models.*;

import java.io.IOException;
import java.rmi.RemoteException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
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
                        case "GET /api/admin/stats" ->
                                Json.adminStats(rmi.call(r -> r.adminStats(token)));
                        case "POST /api/admin/movies/add" -> {
                            int minutes = parseInt(p.get("minutes"), "Thời lượng phim không hợp lệ.");
                            yield Json.movie(
                                    rmi.call(
                                            r ->
                                                    r.addMovie(
                                                            token,
                                                            p.get("title"),
                                                            p.get("genre"),
                                                            minutes,
                                                            p.get("rating"),
                                                            p.get("description"),
                                                            p.get("color"))));
                        }
                        case "POST /api/admin/movies/update" -> {
                            int minutes = parseInt(p.get("minutes"), "Thời lượng phim không hợp lệ.");
                            yield Json.movie(
                                    rmi.call(
                                            r ->
                                                    r.updateMovie(
                                                            token,
                                                            p.get("movieId"),
                                                            p.get("title"),
                                                            p.get("genre"),
                                                            minutes,
                                                            p.get("rating"),
                                                            p.get("description"),
                                                            p.get("color"))));
                        }
                        case "POST /api/admin/movies/delete" -> {
                            rmi.call(
                                    r -> {
                                        r.deleteMovie(token, p.get("movieId"));
                                        return null;
                                    });
                            yield Json.obj("ok", true);
                        }
                        case "POST /api/admin/showtimes/add" -> {
                            LocalDateTime startsAt = parseDateTime(p.get("startsAt"));
                            int rows = parseInt(p.get("rows"), "Số hàng ghế không hợp lệ.");
                            int cols = parseInt(p.get("columns"), "Số cột ghế không hợp lệ.");
                            yield Json.show(
                                    rmi.call(
                                            r ->
                                                    r.addShowtime(
                                                            token,
                                                            p.get("movieId"),
                                                            p.get("room"),
                                                            startsAt,
                                                            rows,
                                                            cols)));
                        }
                        case "POST /api/admin/showtimes/update" -> {
                            LocalDateTime startsAt = parseDateTime(p.get("startsAt"));
                            int rows = parseInt(p.get("rows"), "Số hàng ghế không hợp lệ.");
                            int cols = parseInt(p.get("columns"), "Số cột ghế không hợp lệ.");
                            yield Json.show(
                                    rmi.call(
                                            r ->
                                                    r.updateShowtime(
                                                            token,
                                                            p.get("showtimeId"),
                                                            p.get("movieId"),
                                                            p.get("room"),
                                                            startsAt,
                                                            rows,
                                                            cols)));
                        }
                        case "GET /api/admin/pricing" ->
                                Json.pricing(rmi.call(r -> r.pricingConfig(token)));
                        case "POST /api/admin/pricing" -> {
                            PricingConfig cfg =
                                    new PricingConfig(
                                            parseLong(p.get("basePrice"), "Giá cơ bản không hợp lệ."),
                                            parseLong(p.get("vipSurcharge"), "Phụ thu VIP không hợp lệ."),
                                            parseLong(p.get("coupleSurcharge"), "Phụ thu ghế đôi không hợp lệ."),
                                            parseLong(p.get("weekendSurcharge"), "Phụ thu cuối tuần không hợp lệ."),
                                            parseLong(p.get("holidaySurcharge"), "Phụ thu ngày lễ không hợp lệ."),
                                            parseLong(p.get("earlyLateDiscount"), "Giảm giá suất sớm/muộn không hợp lệ."),
                                            parseHolidays(p.get("holidays")));
                            yield Json.pricing(rmi.call(r -> r.updatePricingConfig(token, cfg)));
                        }
                        case "POST /api/admin/showtimes/delete" -> {
                            rmi.call(
                                    r -> {
                                        r.deleteShowtime(token, p.get("showtimeId"));
                                        return null;
                                    });
                            yield Json.obj("ok", true);
                        }
                        case "GET /api/admin/rooms" ->
                                rmi.call(r -> r.rooms(token));
                        case "POST /api/admin/rooms/add" ->
                                rmi.call(r -> r.addRoom(token, p.get("room")));
                        case "POST /api/admin/rooms/delete" ->
                                rmi.call(r -> r.deleteRoom(token, p.get("room")));
                        case "GET /api/admin/bookings" ->
                                rmi.call(r -> r.allBookings(token)).stream().map(Json::booking).toList();
                        case "POST /api/admin/bookings/cancel" ->
                                Json.booking(rmi.call(r -> r.adminCancel(token, p.get("bookingId"))));
                        default -> null;
                    };
            if (result == null && !route.equals("POST /api/logout"))
                HttpUtil.json(ex, 404, error("NOT_FOUND", "Không có API " + route));
            else HttpUtil.json(ex, 200, result);
        } catch (CinemaException e) {
            int status =
                    switch (e.code()) {
                        case "AUTH" -> 401;
                        case "FORBIDDEN" -> 403;
                        case "SEAT_TAKEN", "CONFLICT", "IN_USE" -> 409;
                        case "NOT_FOUND" -> 404;
                        default -> 400;
                    };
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

    private static int parseInt(String raw, String msg) throws CinemaException {
        try {
            return Integer.parseInt(raw == null ? "" : raw.trim());
        } catch (NumberFormatException e) {
            throw new CinemaException("VALIDATION", msg);
        }
    }

    private static long parseLong(String raw, String msg) throws CinemaException {
        try {
            return Long.parseLong(raw == null ? "" : raw.trim());
        } catch (NumberFormatException e) {
            throw new CinemaException("VALIDATION", msg);
        }
    }

    private static LocalDateTime parseDateTime(String raw) throws CinemaException {
        try {
            return LocalDateTime.parse(raw == null ? "" : raw.trim());
        } catch (DateTimeParseException e) {
            throw new CinemaException("VALIDATION", "Thời gian chiếu không hợp lệ.");
        }
    }

    private static Set<LocalDate> parseHolidays(String raw) throws CinemaException {
        Set<LocalDate> set = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) return set;
        for (String part : raw.split("[,\\s]+")) {
            String s = part.trim();
            if (s.isEmpty()) continue;
            try {
                set.add(LocalDate.parse(s));
            } catch (DateTimeParseException e) {
                throw new CinemaException("VALIDATION", "Ngày lễ không hợp lệ (định dạng YYYY-MM-DD): " + s);
            }
        }
        return set;
    }

    private static Object error(String code, String message) {
        return Json.obj("error", Json.obj("code", code, "message", message));
    }
}
