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
                } catch (ClassNotFoundException | ClassCastException e) {
                    throw new IOException("File dữ liệu không hợp lệ.", e);
                }
            } else commit(SeedData.create(clock));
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
     * <ul>
     *   <li>Ngày chưa có lịch: thêm lịch mới (kèm vài ghế đặt mẫu).
     *   <li>Suất chưa chiếu và chưa có vé của người dùng thật: cập nhật theo lịch mới.
     *   <li>Suất đã chiếu hoặc đã có người đặt: giữ nguyên, không đụng vào vé.
     * </ul>
     */
    void ensureSchedule(LocalDateTime now) throws IOException {
        LocalDate today = now.toLocalDate();
        LocalDate end = today.plusDays(SeedData.DAYS_AHEAD);
        Map<String, Showtime> wanted = new HashMap<>();
        for (LocalDate d = today; d.isBefore(end); d = d.plusDays(1))
            wanted.putAll(SeedData.showsFor(d));

        Set<String> realBooked = new HashSet<>();
        for (Booking b : state.bookings().values())
            if (!b.id().startsWith("DEMO-")) realBooked.add(b.showtimeId());

        Map<String, Showtime> shows = new HashMap<>(state.shows());
        Map<String, Booking> bookings = new HashMap<>(state.bookings());
        boolean changed = false;

        // Bỏ các suất cũ không còn trong lịch mới (chỉ khi chưa chiếu và chưa ai đặt thật).
        for (Showtime old : state.shows().values()) {
            LocalDate date = old.startsAt().toLocalDate();
            boolean inRange = !date.isBefore(today) && date.isBefore(end);
            if (inRange
                    && !wanted.containsKey(old.id())
                    && old.startsAt().isAfter(now)
                    && !realBooked.contains(old.id())) {
                shows.remove(old.id());
                bookings.values().removeIf(b -> b.showtimeId().equals(old.id()));
                changed = true;
            }
        }
        // Thêm / cập nhật theo lịch mới.
        for (Showtime show : wanted.values()) {
            Showtime old = shows.get(show.id());
            if (old == null) {
                if (!show.startsAt().isAfter(now)) continue; // không tạo suất đã qua
                shows.put(show.id(), show);
                Booking demo = SeedData.demoBooking(show, now);
                bookings.put(demo.id(), demo);
                changed = true;
            } else if (!old.equals(show)
                    && old.startsAt().isAfter(now)
                    && !realBooked.contains(old.id())) {
                shows.put(show.id(), show);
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
