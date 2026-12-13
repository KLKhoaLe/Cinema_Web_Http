package vn.khoa.cinema.rmiserver;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import vn.khoa.cinema.common.Models.*;

/** Một server / một file. FileLock ngăn hai server cùng ghi một bộ dữ liệu. */
final class FileStore implements AutoCloseable {
    private final Path file;
    private final FileChannel lockChannel;
    private final FileLock fileLock;
    private State state;

    FileStore(Path directory, Clock clock) throws IOException {
        Files.createDirectories(directory);
        file = directory.resolve("cinema.bin");
        lockChannel =
                FileChannel.open(
                        directory.resolve("server.lock"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE);
        FileLock acquired;
        try {
            acquired = lockChannel.tryLock();
        } catch (OverlappingFileLockException e) {
            lockChannel.close();
            throw new IOException("Bộ dữ liệu đang được server khác sử dụng.", e);
        }
        if (acquired == null) {
            lockChannel.close();
            throw new IOException("Bộ dữ liệu đang được server khác sử dụng.");
        }
        fileLock = acquired;
        try {
            if (Files.exists(file)) {
                try (ObjectInputStream input = new ObjectInputStream(Files.newInputStream(file))) {
                    input.setObjectInputFilter(
                            ObjectInputFilter.Config.createFilter(
                                    "maxdepth=30;maxrefs=1000000;maxbytes=50000000;vn.khoa.cinema.**;java.base/*;!*"));
                    state = (State) input.readObject();
                } catch (InvalidClassException e) {
                    System.out.println("[RMI] Cập nhật định dạng dữ liệu mới (thêm phân quyền admin).");
                    commit(SeedData.create(clock));
                } catch (ClassNotFoundException | ClassCastException e) {
                    throw new IOException("File dữ liệu không hợp lệ.", e);
                }
            } else commit(SeedData.create(clock));
            // Bổ sung tài khoản admin mặc định nếu dữ liệu cũ chưa có.
            if (!state.users().containsKey("admin")) {
                State fresh = SeedData.create(clock);
                Map<String, User> users = new HashMap<>(state.users());
                users.put("admin", fresh.users().get("admin"));
                commit(state.withUsers(users));
            }
            // Bổ sung lịch cho những ngày tới còn trống.
            ensureSchedule(LocalDateTime.now(clock));
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    /**
     * Đảm bảo luôn có lịch chiếu cho {@link SeedData#DAYS_AHEAD} ngày tới. Gọi trong
     * synchronized(store).
     *
     * <p>Chỉ tạo lịch cho NGÀY CHƯA CÓ SUẤT NÀO. Ngày đã có suất (kể cả suất admin thêm / sửa)
     * thì giữ nguyên hoàn toàn, nên không ghi đè thay đổi của trang quản trị. Bỏ qua phim đã bị
     * admin xóa; giá tính theo bảng giá hiện tại.
     */
    void ensureSchedule(LocalDateTime now) throws IOException {
        LocalDate today = now.toLocalDate();
        LocalDate end = today.plusDays(SeedData.DAYS_AHEAD);
        Set<LocalDate> scheduledDays = new HashSet<>();
        for (Showtime s : state.shows().values()) scheduledDays.add(s.startsAt().toLocalDate());

        Map<String, Showtime> shows = new HashMap<>(state.shows());
        Map<String, Booking> bookings = new HashMap<>(state.bookings());
        boolean changed = false;
        for (LocalDate d = today; d.isBefore(end); d = d.plusDays(1)) {
            if (scheduledDays.contains(d)) continue;
            for (Showtime show : SeedData.showsFor(d, state.pricing()).values()) {
                if (!show.startsAt().isAfter(now)) continue; // không tạo suất đã qua
                if (!state.movies().containsKey(show.movieId())) continue; // phim đã bị xóa
                if (shows.containsKey(show.id())) continue;
                shows.put(show.id(), show);
                Booking demo = SeedData.demoBooking(show, state.pricing(), now);
                bookings.put(demo.id(), demo);
                changed = true;
            }
        }
        if (changed)
            commit(
                    new State(
                            state.users(),
                            state.movies(),
                            shows,
                            bookings,
                            state.pricing(),
                            state.rooms(),
                            state.revision() + 1));
    }

    State current() {
        return state;
    } // Chỉ truy cập trong synchronized(store).

    void commit(State next) throws IOException {
        Path temporary = file.resolveSibling("cinema.tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary.toFile());
                    ObjectOutputStream output = new ObjectOutputStream(stream)) {
                output.writeObject(next);
                output.flush();
                stream.getFD().sync();
            }
            // Không fallback sang ghi đè không nguyên tử: lỗi lưu phải giữ nguyên trạng thái cũ.
            Files.move(
                    temporary,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            state = next;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @Override
    public void close() throws IOException {
        fileLock.release();
        lockChannel.close();
    }
}
