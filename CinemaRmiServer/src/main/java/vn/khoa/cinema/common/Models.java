package vn.khoa.cinema.common;

import java.io.Serializable;
import java.time.*;
import java.util.*;

/** DTO bất biến: RMI truyền bản sao dữ liệu, không truyền đối tượng lưu trữ của server. */
public final class Models {
    private Models() {}

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final int CLEANUP_MINUTES = 15;
    public static final List<String> ROOMS =
            List.of("Phòng 01", "Phòng 02", "Phòng 03", "Phòng 04", "Phòng 05");
    public static final List<String> FORMATS = List.of("2D", "3D", "IMAX");

    public enum SeatType {
        NORMAL,
        VIP,
        COUPLE
    }

    public record Movie(
            String id,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color)
            implements Serializable {}

    public record Showtime(
            String id,
            String movieId,
            String room,
            LocalDateTime startsAt,
            int rows,
            int columns,
            long price,
            String format)
            implements Serializable {
        public LocalDateTime endsAt(int movieMinutes) {
            return startsAt.plusMinutes(movieMinutes + CLEANUP_MINUTES);
        }

        public SeatType seatType(String seat) {
            if (seat == null || seat.isEmpty()) return SeatType.NORMAL;
            int row = seat.charAt(0) - 'A';
            if (rows >= 3 && row == rows - 1) return SeatType.COUPLE;
            if (rows >= 4 && row >= 2 && row < rows - 1) return SeatType.VIP;
            if (rows == 3 && row == 1) return SeatType.VIP;
            return SeatType.NORMAL;
        }
    }

    public record PricingConfig(
            long basePrice,
            long vipSurcharge,
            long coupleSurcharge,
            long surcharge3D,
            long surchargeIMAX,
            long weekendSurcharge,
            long holidaySurcharge,
            long earlyLateDiscount,
            Set<LocalDate> holidays)
            implements Serializable {
        public PricingConfig {
            holidays = Set.copyOf(holidays);
        }

        public static PricingConfig defaultConfig() {
            return new PricingConfig(
                    75000,
                    20000,
                    45000,
                    30000,
                    60000,
                    15000,
                    25000,
                    10000,
                    Set.of(
                            LocalDate.of(2026, 1, 1),
                            LocalDate.of(2026, 4, 30),
                            LocalDate.of(2026, 5, 1),
                            LocalDate.of(2026, 9, 2)));
        }

        public long showNormalPrice(Showtime show) {
            long p = basePrice;
            if ("3D".equals(show.format())) p += surcharge3D;
            else if ("IMAX".equals(show.format())) p += surchargeIMAX;

            LocalDate date = show.startsAt().toLocalDate();
            if (holidays.contains(date)) {
                p += holidaySurcharge;
            } else if (date.getDayOfWeek().getValue() >= 5) { // Thứ 6, Thứ 7, Chủ Nhật
                p += weekendSurcharge;
            }

            int hour = show.startsAt().getHour();
            if (hour < 10 || hour >= 22) {
                p = Math.max(10000, p - earlyLateDiscount);
            }
            return p;
        }

        public long seatPrice(Showtime show, SeatType type) {
            long normal = showNormalPrice(show);
            return switch (type) {
                case NORMAL -> normal;
                case VIP -> normal + vipSurcharge;
                case COUPLE -> normal + coupleSurcharge;
            };
        }

        public long seatPrice(Showtime show, String seat) {
            return seatPrice(show, show.seatType(seat));
        }
    }

    public record Session(String token, String username, String displayName, boolean admin)
            implements Serializable {}

    public record AdminStats(
            int movieCount,
            int showtimeCount,
            int activeBookingCount,
            int cancelledBookingCount,
            long totalRevenue)
            implements Serializable {}

    public record SeatMap(
            Showtime showtime,
            Set<String> booked,
            long revision,
            long normalPrice,
            long vipPrice,
            long couplePrice)
            implements Serializable {
        public SeatMap {
            booked = Set.copyOf(booked);
        }
    }

    public record Booking(
            String id,
            String username,
            String showtimeId,
            List<String> seats,
            long total,
            LocalDateTime createdAt,
            boolean cancelled,
            String requestId)
            implements Serializable {
        public Booking {
            seats = List.copyOf(seats);
        }

        public Booking cancel() {
            return new Booking(id, username, showtimeId, seats, total, createdAt, true, requestId);
        }
    }
}
