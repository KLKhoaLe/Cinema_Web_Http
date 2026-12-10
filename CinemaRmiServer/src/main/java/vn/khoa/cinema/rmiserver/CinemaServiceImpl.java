package vn.khoa.cinema.rmiserver;

import vn.khoa.cinema.common.*;
import vn.khoa.cinema.common.Models.*;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Nơi tập trung quy tắc nghiệp vụ. RMI có thể gọi nhiều phương thức này đồng thời. */
public final class CinemaServiceImpl implements CinemaService, AutoCloseable {
    private record LoginSession(String username, Instant expiresAt) {}

    private final FileStore store;
    private final Clock clock;
    private final Map<String, LoginSession> sessions = new ConcurrentHashMap<>();

    public CinemaServiceImpl(java.nio.file.Path data, Clock clock) throws IOException {
        this.clock = clock;
        this.store = new FileStore(data, clock);
    }

    @Override
    public String ping() {
        return VERSION;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static void log(String message) {
        System.out.printf("[%tT] [RMI] %s%n", new Date(), message);
    }

    private CinemaException error(String code, String message) {
        return new CinemaException(code, message);
    }

    private String user(String token) throws CinemaException {
        LoginSession session = token == null ? null : sessions.get(token);
        if (session == null || !clock.instant().isBefore(session.expiresAt())) {
            if (token != null) sessions.remove(token);
            throw error("AUTH", "Phiên đã hết hạn. Vui lòng đăng nhập lại.");
        }
        return session.username();
    }

    private Session createSession(User account) {
        sessions.forEach(
                (key, value) -> {
                    if (!clock.instant().isBefore(value.expiresAt())) sessions.remove(key);
                });
        String token = UUID.randomUUID().toString();
        sessions.put(
                token,
                new LoginSession(account.username(), clock.instant().plus(Duration.ofHours(8))));
        return new Session(token, account.username(), account.displayName(), account.admin());
    }

    private User requireAdmin(String token) throws CinemaException {
        String name = user(token);
        User account;
        synchronized (store) {
            account = store.current().users().get(name);
        }
        if (account == null) throw error("AUTH", "Tài khoản không còn tồn tại.");
        if (!account.admin())
            throw error("FORBIDDEN", "Chức năng này chỉ dành cho quản trị viên.");
        return account;
    }

    private String normalize(String username) throws CinemaException {
        if (username == null || !username.trim().matches("[A-Za-z0-9_]{3,24}"))
            throw error(
                    "VALIDATION", "Tên đăng nhập: 3–24 ký tự, gồm chữ không dấu, số hoặc dấu _.");
        return username.trim().toLowerCase(Locale.ROOT);
    }

    private void validatePassword(String password) throws CinemaException {
        if (password == null || password.length() < 8 || password.length() > 72)
            throw error("VALIDATION", "Mật khẩu cần từ 8 đến 72 ký tự.");
    }

    @Override
    public Session register(String username, String displayName, String password)
            throws CinemaException {
        String name = normalize(username);
        validatePassword(password);
        if (displayName == null || displayName.isBlank() || displayName.trim().length() > 60)
            throw error("VALIDATION", "Họ tên cần từ 1 đến 60 ký tự.");
        User account = new User(name, displayName.trim(), PasswordHasher.hash(password), false);
        synchronized (store) {
            State current = store.current();
            if (current.users().containsKey(name))
                throw error("USERNAME_TAKEN", "Tên đăng nhập đã được sử dụng.");
            Map<String, User> users = new HashMap<>(current.users());
            users.put(name, account);
            save(current.withUsers(users));
        }
        log("REGISTER " + name);
        return createSession(account);
    }

    @Override
    public Session login(String username, String password) throws CinemaException {
        String name = normalize(username);
        validatePassword(password);
        User account;
        synchronized (store) {
            account = store.current().users().get(name);
        }
        if (account == null || !PasswordHasher.verify(password, account.passwordHash()))
            throw error("LOGIN", "Tên đăng nhập hoặc mật khẩu không đúng.");
        log("LOGIN " + name);
        return createSession(account);
    }

    @Override
    public Session session(String token) throws CinemaException {
        String name = user(token);
        User account;
        synchronized (store) {
            account = store.current().users().get(name);
        }
        if (account == null) throw error("AUTH", "Tài khoản không còn tồn tại.");
        return new Session(token, account.username(), account.displayName(), account.admin());
    }

    @Override
    public void logout(String token) {
        if (token != null && sessions.remove(token) != null) log("LOGOUT");
    }

    @Override
    public List<Movie> movies(String token) throws CinemaException {
        user(token);
        synchronized (store) {
            return store.current().movies().values().stream()
                    .sorted(Comparator.comparing(Movie::id))
                    .toList();
        }
    }

    @Override
    public List<Showtime> showtimes(String token) throws CinemaException {
        user(token);
        synchronized (store) {
            return store.current().shows().values().stream()
                    .sorted(Comparator.comparing(Showtime::startsAt).thenComparing(Showtime::room))
                    .toList();
        }
    }

    private Showtime show(String id) throws CinemaException {
        Showtime show = id == null ? null : store.current().shows().get(id);
        if (show == null) throw error("NOT_FOUND", "Không tìm thấy suất chiếu.");
        return show;
    }

    private Set<String> occupied(String showId) {
        Set<String> seats = new HashSet<>();
        for (Booking booking : store.current().bookings().values())
            if (!booking.cancelled() && booking.showtimeId().equals(showId))
                seats.addAll(booking.seats());
        return seats;
    }

    @Override
    public SeatMap seatMap(String token, String showtimeId) throws CinemaException {
        user(token);
        synchronized (store) {
            return new SeatMap(show(showtimeId), occupied(showtimeId), store.current().revision());
        }
    }

    @Override
    public Booking book(String token, String showtimeId, List<String> requested, String requestId)
            throws CinemaException {
        String username = user(token);
        if (requested == null
                || requested.isEmpty()
                || requested.size() > 6
                || requested.stream().anyMatch(Objects::isNull))
            throw error("VALIDATION", "Mỗi đơn cần chọn từ 1 đến 6 ghế.");
        if (new HashSet<>(requested).size() != requested.size())
            throw error("VALIDATION", "Danh sách ghế bị trùng.");
        if (requestId == null || !requestId.matches("[A-Za-z0-9-]{8,64}"))
            throw error("VALIDATION", "Mã yêu cầu không hợp lệ.");
        List<String> seats = requested.stream().sorted().toList();
        Booking result;
        long revision;
        synchronized (store) {
            // Retry cùng requestId trả lại đơn cũ, tránh tạo hai đơn khi mất phản hồi mạng.
            for (Booking old : store.current().bookings().values()) {
                if (old.username().equals(username) && old.requestId().equals(requestId)) {
                    if (!old.showtimeId().equals(showtimeId) || !old.seats().equals(seats))
                        throw error("REQUEST_REUSED", "Mã yêu cầu đã được dùng cho nội dung khác.");
                    return old;
                }
            }
            Showtime show = show(showtimeId);
            if (!now().isBefore(show.startsAt().minusMinutes(5)))
                throw error("CLOSED", "Ngừng đặt vé từ 5 phút trước giờ chiếu.");
            Set<String> valid = new HashSet<>();
            for (int row = 0; row < show.rows(); row++)
                for (int col = 1; col <= show.columns(); col++)
                    valid.add("" + (char) ('A' + row) + col);
            if (!valid.containsAll(seats))
                throw error("VALIDATION", "Có ghế không tồn tại trong phòng.");
            Set<String> conflict = occupied(showtimeId);
            conflict.retainAll(seats);
            if (!conflict.isEmpty())
                throw error(
                        "SEAT_TAKEN",
                        "Ghế "
                                + String.join(", ", new TreeSet<>(conflict))
                                + " vừa được đặt. Vui lòng chọn lại.");
            result =
                    new Booking(
                            "VE-" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT),
                            username,
                            showtimeId,
                            seats,
                            Math.multiplyExact(show.price(), seats.size()),
                            now(),
                            false,
                            requestId);
            Map<String, Booking> bookings = new HashMap<>(store.current().bookings());
            bookings.put(result.id(), result);
            // KIỂM TRA + TẠO ĐƠN + LƯU FILE cùng một khóa: không ai chen vào giữa.
            save(store.current().withBookings(bookings));
            revision = store.current().revision();
        }
        log("BOOK " + result.id() + " user=" + username + " show=" + showtimeId + " seats=" + seats);
        return result;
    }

    @Override
    public List<Booking> myBookings(String token) throws CinemaException {
        String username = user(token);
        synchronized (store) {
            return store.current().bookings().values().stream()
                    .filter(b -> b.username().equals(username))
                    .sorted(
                            Comparator.comparing(Booking::createdAt)
                                    .reversed()
                                    .thenComparing(Booking::id))
                    .toList();
        }
    }

    @Override
    public Booking cancel(String token, String bookingId) throws CinemaException {
        String username = user(token);
        Booking result;
        long revision;
        synchronized (store) {
            Booking old = bookingId == null ? null : store.current().bookings().get(bookingId);
            if (old == null || !old.username().equals(username))
                throw error("NOT_FOUND", "Không tìm thấy vé thuộc tài khoản này.");
            if (old.cancelled()) return old;
            if (!now().isBefore(show(old.showtimeId()).startsAt().minusMinutes(30)))
                throw error("CANCEL_CLOSED", "Chỉ được hủy khi còn hơn 30 phút trước giờ chiếu.");
            result = old.cancel();
            Map<String, Booking> bookings = new HashMap<>(store.current().bookings());
            bookings.put(result.id(), result);
            save(store.current().withBookings(bookings));
            revision = store.current().revision();
        }
        log("CANCEL " + result.id() + " user=" + username);
        return result;
    }

    // ---------------- Quản trị (chỉ dành cho admin) ----------------

    @Override
    public AdminStats adminStats(String token) throws CinemaException {
        requireAdmin(token);
        synchronized (store) {
            State s = store.current();
            int active = 0;
            int cancelled = 0;
            long revenue = 0;
            for (Booking b : s.bookings().values()) {
                if (b.cancelled()) {
                    cancelled++;
                } else {
                    active++;
                    revenue += b.total();
                }
            }
            return new AdminStats(s.movies().size(), s.shows().size(), active, cancelled, revenue);
        }
    }

    private Movie buildValidatedMovie(
            String id,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color)
            throws CinemaException {
        if (title == null || title.isBlank() || title.trim().length() > 100)
            throw error("VALIDATION", "Tên phim cần từ 1 đến 100 ký tự.");
        if (genre == null || genre.isBlank() || genre.trim().length() > 40)
            throw error("VALIDATION", "Thể loại cần từ 1 đến 40 ký tự.");
        if (minutes < 1 || minutes > 600)
            throw error("VALIDATION", "Thời lượng phim phải từ 1 đến 600 phút.");
        String cleanRating = rating == null ? "" : rating.trim().toUpperCase(Locale.ROOT);
        if (!List.of("P", "K", "T13", "T16", "T18").contains(cleanRating))
            throw error("VALIDATION", "Phân loại tuổi phải là P, K, T13, T16 hoặc T18.");
        String cleanDesc = description == null ? "" : description.trim();
        if (cleanDesc.length() > 500)
            throw error("VALIDATION", "Mô tả phim tối đa 500 ký tự.");
        String cleanColor = color == null || color.isBlank() ? "#3B6869" : color.trim();
        if (!cleanColor.matches("#[0-9A-Fa-f]{6}"))
            throw error("VALIDATION", "Mã màu poster không hợp lệ (ví dụ #3B6869).");
        return new Movie(
                id,
                title.trim(),
                genre.trim(),
                minutes,
                cleanRating,
                cleanDesc,
                cleanColor);
    }

    @Override
    public Movie addMovie(
            String token,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color)
            throws CinemaException {
        User admin = requireAdmin(token);
        Movie validated = buildValidatedMovie("", title, genre, minutes, rating, description, color);

        Movie movie;
        synchronized (store) {
            State current = store.current();
            int maxId = 0;
            for (String key : current.movies().keySet()) {
                if (key.startsWith("M")) {
                    try {
                        maxId = Math.max(maxId, Integer.parseInt(key.substring(1)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            String id = "M%02d".formatted(maxId + 1);
            movie =
                    new Movie(
                            id,
                            validated.title(),
                            validated.genre(),
                            validated.minutes(),
                            validated.rating(),
                            validated.description(),
                            validated.color());
            Map<String, Movie> movies = new LinkedHashMap<>(current.movies());
            movies.put(id, movie);
            save(current.withMovies(movies));
        }
        log("ADMIN_ADD_MOVIE " + movie.id() + " by=" + admin.username());
        return movie;
    }

    @Override
    public Movie updateMovie(
            String token,
            String movieId,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color)
            throws CinemaException {
        User admin = requireAdmin(token);
        if (movieId == null || movieId.isBlank())
            throw error("VALIDATION", "Thiếu mã phim.");
        Movie updated = buildValidatedMovie(movieId.trim(), title, genre, minutes, rating, description, color);
        synchronized (store) {
            State current = store.current();
            if (!current.movies().containsKey(updated.id()))
                throw error("NOT_FOUND", "Không tìm thấy phim.");
            Map<String, Movie> movies = new LinkedHashMap<>(current.movies());
            movies.put(updated.id(), updated);
            save(current.withMovies(movies));
        }
        log("ADMIN_UPDATE_MOVIE " + updated.id() + " by=" + admin.username());
        return updated;
    }

    @Override
    public void deleteMovie(String token, String movieId) throws CinemaException {
        User admin = requireAdmin(token);
        if (movieId == null || movieId.isBlank())
            throw error("VALIDATION", "Thiếu mã phim.");
        synchronized (store) {
            State current = store.current();
            if (!current.movies().containsKey(movieId))
                throw error("NOT_FOUND", "Không tìm thấy phim.");
            boolean hasShows =
                    current.shows().values().stream().anyMatch(s -> s.movieId().equals(movieId));
            if (hasShows)
                throw error("IN_USE", "Không thể xóa phim đang có suất chiếu. Hãy xóa suất chiếu trước.");
            Map<String, Movie> movies = new LinkedHashMap<>(current.movies());
            movies.remove(movieId);
            save(current.withMovies(movies));
        }
        log("ADMIN_DELETE_MOVIE " + movieId + " by=" + admin.username());
    }

    private String validateShowtimeInput(
            String movieId,
            String room,
            LocalDateTime startsAt,
            int rows,
            int columns,
            long price)
            throws CinemaException {
        if (movieId == null || movieId.isBlank())
            throw error("VALIDATION", "Vui lòng chọn phim.");
        if (room == null || room.isBlank() || room.trim().length() > 30)
            throw error("VALIDATION", "Tên phòng cần từ 1 đến 30 ký tự.");
        if (startsAt == null)
            throw error("VALIDATION", "Thời gian chiếu không hợp lệ.");
        if (rows < 1 || rows > 15 || columns < 1 || columns > 20)
            throw error("VALIDATION", "Số hàng (1–15) và số cột (1–20) không hợp lệ.");
        if (price < 1000 || price > 10_000_000)
            throw error("VALIDATION", "Giá vé phải từ 1.000 đến 10.000.000 đ.");
        return room.trim();
    }

    @Override
    public Showtime addShowtime(
            String token,
            String movieId,
            String room,
            LocalDateTime startsAt,
            int rows,
            int columns,
            long price)
            throws CinemaException {
        User admin = requireAdmin(token);
        String cleanRoom = validateShowtimeInput(movieId, room, startsAt, rows, columns, price);
        Showtime created;
        synchronized (store) {
            State current = store.current();
            if (!current.movies().containsKey(movieId))
                throw error("NOT_FOUND", "Không tìm thấy phim đã chọn.");
            boolean conflict =
                    current.shows().values().stream()
                            .anyMatch(
                                    s ->
                                            s.room().equalsIgnoreCase(cleanRoom)
                                                    && s.startsAt().equals(startsAt));
            if (conflict)
                throw error("CONFLICT", "Phòng này đã có suất chiếu vào thời điểm đã chọn.");
            String id =
                    startsAt.toLocalDate()
                            + "-"
                            + cleanRoom.replaceAll("[^A-Za-z0-9]", "")
                            + "-"
                            + String.format("%02d%02d", startsAt.getHour(), startsAt.getMinute());
            if (current.shows().containsKey(id))
                id = id + "-" + UUID.randomUUID().toString().substring(0, 4);
            created = new Showtime(id, movieId, cleanRoom, startsAt, rows, columns, price);
            Map<String, Showtime> shows = new LinkedHashMap<>(current.shows());
            shows.put(id, created);
            save(current.withShows(shows));
        }
        log("ADMIN_ADD_SHOW " + created.id() + " by=" + admin.username());
        return created;
    }

    @Override
    public Showtime updateShowtime(
            String token,
            String showtimeId,
            String movieId,
            String room,
            LocalDateTime startsAt,
            int rows,
            int columns,
            long price)
            throws CinemaException {
        User admin = requireAdmin(token);
        if (showtimeId == null || showtimeId.isBlank())
            throw error("VALIDATION", "Thiếu mã suất chiếu.");
        String cleanRoom = validateShowtimeInput(movieId, room, startsAt, rows, columns, price);
        Showtime updated;
        synchronized (store) {
            State current = store.current();
            if (!current.shows().containsKey(showtimeId))
                throw error("NOT_FOUND", "Không tìm thấy suất chiếu.");
            if (!current.movies().containsKey(movieId))
                throw error("NOT_FOUND", "Không tìm thấy phim đã chọn.");
            boolean conflict =
                    current.shows().values().stream()
                            .anyMatch(
                                    s ->
                                            !s.id().equals(showtimeId)
                                                    && s.room().equalsIgnoreCase(cleanRoom)
                                                    && s.startsAt().equals(startsAt));
            if (conflict)
                throw error("CONFLICT", "Phòng này đã có suất chiếu vào thời điểm đã chọn.");

            Set<String> validSeats = new HashSet<>();
            for (int r = 0; r < rows; r++)
                for (int c = 1; c <= columns; c++)
                    validSeats.add("" + (char) ('A' + r) + c);
            Set<String> booked = occupied(showtimeId);
            if (!validSeats.containsAll(booked))
                throw error(
                        "IN_USE",
                        "Không thể thu nhỏ phòng chiếu vì đã có ghế được đặt ngoài kích thước mới.");

            updated = new Showtime(showtimeId, movieId, cleanRoom, startsAt, rows, columns, price);
            Map<String, Showtime> shows = new LinkedHashMap<>(current.shows());
            shows.put(showtimeId, updated);
            save(current.withShows(shows));
        }
        log("ADMIN_UPDATE_SHOW " + updated.id() + " by=" + admin.username());
        return updated;
    }

    @Override
    public void deleteShowtime(String token, String showtimeId) throws CinemaException {
        User admin = requireAdmin(token);
        if (showtimeId == null || showtimeId.isBlank())
            throw error("VALIDATION", "Thiếu mã suất chiếu.");
        synchronized (store) {
            State current = store.current();
            if (!current.shows().containsKey(showtimeId))
                throw error("NOT_FOUND", "Không tìm thấy suất chiếu.");
            boolean hasActiveBooking =
                    current.bookings().values().stream()
                            .anyMatch(b -> !b.cancelled() && b.showtimeId().equals(showtimeId));
            if (hasActiveBooking)
                throw error("IN_USE", "Không thể xóa suất chiếu đã có vé đặt hiệu lực.");
            Map<String, Showtime> shows = new LinkedHashMap<>(current.shows());
            shows.remove(showtimeId);
            save(current.withShows(shows));
        }
        log("ADMIN_DELETE_SHOW " + showtimeId + " by=" + admin.username());
    }

    @Override
    public List<Booking> allBookings(String token) throws CinemaException {
        requireAdmin(token);
        synchronized (store) {
            return store.current().bookings().values().stream()
                    .sorted(
                            Comparator.comparing(Booking::createdAt)
                                    .reversed()
                                    .thenComparing(Booking::id))
                    .toList();
        }
    }

    @Override
    public Booking adminCancel(String token, String bookingId) throws CinemaException {
        User admin = requireAdmin(token);
        Booking result;
        synchronized (store) {
            Booking old = bookingId == null ? null : store.current().bookings().get(bookingId);
            if (old == null) throw error("NOT_FOUND", "Không tìm thấy đơn đặt vé.");
            if (old.cancelled()) return old;
            result = old.cancel();
            Map<String, Booking> bookings = new HashMap<>(store.current().bookings());
            bookings.put(result.id(), result);
            save(store.current().withBookings(bookings));
        }
        log("ADMIN_CANCEL " + result.id() + " by=" + admin.username());
        return result;
    }

    private void save(State state) throws CinemaException {
        try {
            store.commit(state);
        } catch (IOException e) {
            System.err.println("SAVE FAILED: " + e);
            throw error("STORAGE", "Không lưu được dữ liệu. Giao dịch chưa được ghi nhận.");
        }
    }

    @Override
    public void close() throws IOException {
        store.close();
    }
}
