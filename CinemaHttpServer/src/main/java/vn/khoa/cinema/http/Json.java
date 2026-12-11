package vn.khoa.cinema.http;

import vn.khoa.cinema.common.Models.*;

import java.util.*;

/** Bộ ghi JSON tối giản (không cần thư viện ngoài). Chỉ chuyển DTO nhận từ RMI sang JSON. */
final class Json {
    private Json() {}

    static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }

    static Object session(Session s) {
        return obj("username", s.username(), "displayName", s.displayName(), "admin", s.admin());
    }

    static Object adminStats(AdminStats s) {
        return obj(
                "movieCount", s.movieCount(),
                "showtimeCount", s.showtimeCount(),
                "activeBookingCount", s.activeBookingCount(),
                "cancelledBookingCount", s.cancelledBookingCount(),
                "totalRevenue", s.totalRevenue());
    }

    static Object movie(Movie m) {
        return obj(
                "id", m.id(), "title", m.title(), "genre", m.genre(), "minutes", m.minutes(),
                "rating", m.rating(), "description", m.description(), "color", m.color());
    }

    static Object show(Showtime s) {
        return obj(
                "id", s.id(), "movieId", s.movieId(), "room", s.room(),
                "startsAt", s.startsAt().toString(), "rows", s.rows(), "columns", s.columns(),
                "price", s.price(), "format", s.format());
    }

    static Object seatMap(SeatMap m) {
        return obj(
                "showtime", show(m.showtime()), "booked", new TreeSet<>(m.booked()),
                "revision", m.revision(), "normalPrice", m.normalPrice(),
                "vipPrice", m.vipPrice(), "couplePrice", m.couplePrice());
    }

    static Object pricing(PricingConfig p) {
        return obj(
                "basePrice", p.basePrice(),
                "vipSurcharge", p.vipSurcharge(),
                "coupleSurcharge", p.coupleSurcharge(),
                "surcharge3D", p.surcharge3D(),
                "surchargeIMAX", p.surchargeIMAX(),
                "weekendSurcharge", p.weekendSurcharge(),
                "holidaySurcharge", p.holidaySurcharge(),
                "earlyLateDiscount", p.earlyLateDiscount(),
                "holidays", p.holidays().stream().sorted().map(Object::toString).toList());
    }

    static Object booking(Booking b) {
        return obj(
                "id", b.id(), "username", b.username(), "showtimeId", b.showtimeId(),
                "seats", b.seats(), "total", b.total(),
                "createdAt", b.createdAt().toString(), "cancelled", b.cancelled());
    }

    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        switch (value) {
            case null -> out.append("null");
            case String s -> string(s, out);
            case Number n -> out.append(n);
            case Boolean b -> out.append(b);
            case Map<?, ?> map -> {
                out.append('{');
                boolean first = true;
                for (var e : map.entrySet()) {
                    if (!first) out.append(',');
                    first = false;
                    string(String.valueOf(e.getKey()), out);
                    out.append(':');
                    write(e.getValue(), out);
                }
                out.append('}');
            }
            case Collection<?> list -> {
                out.append('[');
                boolean first = true;
                for (Object item : list) {
                    if (!first) out.append(',');
                    first = false;
                    write(item, out);
                }
                out.append(']');
            }
            default -> string(value.toString(), out);
        }
    }

    private static void string(String s, StringBuilder out) {
        out.append('"');
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '<' -> out.append("\\u003c");
                default -> {
                    if (c < 0x20) out.append("\\u%04x".formatted((int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }
}
