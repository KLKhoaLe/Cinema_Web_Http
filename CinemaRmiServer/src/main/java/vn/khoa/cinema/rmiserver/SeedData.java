package vn.khoa.cinema.rmiserver;

import vn.khoa.cinema.common.Models.*;

import java.time.*;
import java.util.*;

/**
 * Phim hư cấu để demo, lịch {@link #DAYS_AHEAD} ngày, 3 phòng. Mỗi ngày chỉ chiếu một số phim.
 * Không phụ thuộc API hoặc Internet.
 */
final class SeedData {
    static State create(Clock clock) {
        Map<String, Movie> movies = new LinkedHashMap<>();
        add(
                movies,
                "M01",
                "Phía Sau Bình Minh",
                "Phiêu lưu",
                115,
                "T13",
                "Một chuyến tàu cuối cùng đưa ba người bạn đi tìm ngọn hải đăng giữa những miền ký"
                    + " ức.",
                "#3B6869");
        add(
                movies,
                "M02",
                "Mật Mã Thành Phố",
                "Trinh thám",
                125,
                "T16",
                "Một kỹ sư trẻ lần theo chuỗi tín hiệu bí ẩn, khám phá câu chuyện bị lãng quên của"
                    + " thành phố.",
                "#515B79");
        add(
                movies,
                "M03",
                "Nhà Có Bốn Mùa",
                "Gia đình",
                105,
                "P",
                "Bốn thế hệ cùng trở về căn nhà cũ và học cách lắng nghe những điều giản dị.",
                "#947653");
        add(
                movies,
                "M04",
                "Hành Tinh Nhỏ",
                "Hoạt hình",
                95,
                "P",
                "Robot giao thư và chú mèo máy bắt đầu hành trình gieo lại những khu rừng ngoài"
                    + " không gian.",
                "#66855E");
        add(
                movies,
                "M05",
                "Đêm Không Tiếng Động",
                "Hồi hộp",
                110,
                "T18",
                "Trong một đài phát thanh biệt lập, tín hiệu lúc nửa đêm dẫn đến những lựa chọn"
                    + " không thể quay lại.",
                "#665875");
        add(
                movies,
                "M06",
                "Ngày Mai Gặp Lại",
                "Tình cảm",
                120,
                "T13",
                "Hai người xa lạ gặp nhau tại một hiệu sách nhỏ, cùng viết tiếp những dự định còn"
                    + " dang dở.",
                "#A16F69");
        PricingConfig pricing = PricingConfig.defaultConfig();
        Map<String, Showtime> shows = new LinkedHashMap<>();
        LocalDate first = LocalDate.now(clock);
        for (int day = 0; day < DAYS_AHEAD; day++)
            shows.putAll(showsFor(first.plusDays(day), pricing));
        Map<String, User> users = new HashMap<>();
        users.put("khoa", new User("khoa", "Lê Văn Khoa", PasswordHasher.hash("Khoa@123"), false));
        users.put("linh", new User("linh", "Nguyễn Linh", PasswordHasher.hash("Linh@123"), false));
        users.put("admin", new User("admin", "Quản trị viên", PasswordHasher.hash("Admin@123"), true));
        Map<String, Booking> bookings = new HashMap<>();
        for (Showtime show : shows.values()) {
            Booking demo = demoBooking(show, pricing, first.atStartOfDay());
            bookings.put(demo.id(), demo);
        }
        return new State(users, movies, shows, bookings, pricing, 1);
    }

    /** Số ngày lịch chiếu luôn có sẵn tính từ hôm nay. */
    static final int DAYS_AHEAD = 21;

    private static final String[] MOVIE_IDS = {"M01", "M02", "M03", "M04", "M05", "M06"};
    private static final int[] HOURS = {9, 13, 17, 21};

    /**
     * Lịch của một ngày. Mỗi ngày chỉ chiếu 3–4 phim (xoay vòng theo ngày), nên phim không có
     * suất trong ngày sẽ không xuất hiện ở danh sách. Kết quả chỉ phụ thuộc vào ngày, không phụ
     * thuộc thời điểm khởi động server, nên chạy lại bao nhiêu lần cũng ra cùng một lịch.
     */
    static Map<String, Showtime> showsFor(LocalDate date, PricingConfig pricing) {
        int e = (int) Math.floorMod(date.toEpochDay(), 42L);
        boolean weekend = date.getDayOfWeek().getValue() >= 6;
        int count = weekend ? 4 : 3;
        int offset = Math.floorMod(e * 5, MOVIE_IDS.length);
        List<String> today = new ArrayList<>();
        for (int i = 0; i < count; i++) today.add(MOVIE_IDS[(offset + i) % MOVIE_IDS.length]);
        Map<String, Showtime> shows = new LinkedHashMap<>();
        for (int room = 1; room <= 3; room++)
            for (int slot = 0; slot < HOURS.length; slot++) {
                // Ngày thường phòng 3 không chiếu suất sáng.
                if (!weekend && room == 3 && slot == 0) continue;
                String id = date + "-P" + room + "-" + slot;
                String movieId = today.get((room * HOURS.length + slot + e) % count);
                String format =
                        room == 3 && slot >= 2 ? "IMAX" : (room == 2 && slot == 1 ? "3D" : "2D");
                Showtime draft =
                        new Showtime(
                                id,
                                movieId,
                                "Phòng 0" + room,
                                date.atTime(HOURS[slot], 0),
                                6,
                                8,
                                0,
                                format);
                shows.put(
                        id,
                        new Showtime(
                                draft.id(),
                                draft.movieId(),
                                draft.room(),
                                draft.startsAt(),
                                draft.rows(),
                                draft.columns(),
                                pricing.showNormalPrice(draft),
                                draft.format()));
            }
        return shows;
    }

    /** Một số ghế đặt mẫu có chủ sở hữu thật; không giả màu ghế trong giao diện. */
    static Booking demoBooking(Showtime show, PricingConfig pricing, LocalDateTime createdAt) {
        String id = "DEMO-" + show.id();
        List<String> seats =
                Math.floorMod(show.id().hashCode(), 2) == 0
                        ? List.of("C4", "C5")
                        : List.of("D3", "D4", "D5");
        long total = seats.stream().mapToLong(s -> pricing.seatPrice(show, s)).sum();
        return new Booking(id, "linh", show.id(), seats, total, createdAt, false, id);
    }

    private static void add(
            Map<String, Movie> movies,
            String id,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color) {
        movies.put(id, new Movie(id, title, genre, minutes, rating, description, color));
    }
}
