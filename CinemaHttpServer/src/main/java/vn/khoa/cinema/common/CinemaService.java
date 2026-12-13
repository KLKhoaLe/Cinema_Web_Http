package vn.khoa.cinema.common;

import vn.khoa.cinema.common.Models.*;

import java.rmi.*;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Hợp đồng RMI giữa CinemaRmiServer và CinemaHttpServer (RMI client).
 * File này phải GIỐNG HỆT nhau ở cả hai project (cùng package, cùng nội dung).
 */
public interface CinemaService extends Remote {
    String NAME = "CinemaBooking";
    String VERSION = "CINEMA_RMI_V2";

    String ping() throws RemoteException;

    Session register(String username, String displayName, String password)
            throws RemoteException, CinemaException;

    Session login(String username, String password) throws RemoteException, CinemaException;

    /** Kiểm tra token còn hiệu lực -> giúp HTTP server không phải giữ trạng thái phiên. */
    Session session(String token) throws RemoteException, CinemaException;

    void logout(String token) throws RemoteException;

    List<Movie> movies(String token) throws RemoteException, CinemaException;

    List<Showtime> showtimes(String token) throws RemoteException, CinemaException;

    SeatMap seatMap(String token, String showtimeId) throws RemoteException, CinemaException;

    Booking book(String token, String showtimeId, List<String> seats, String requestId)
            throws RemoteException, CinemaException;

    List<Booking> myBookings(String token) throws RemoteException, CinemaException;

    Booking cancel(String token, String bookingId) throws RemoteException, CinemaException;

    // ---------------- Quản trị (chỉ dành cho admin) ----------------
    AdminStats adminStats(String token) throws RemoteException, CinemaException;

    Movie addMovie(
            String token,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color)
            throws RemoteException, CinemaException;

    Movie updateMovie(
            String token,
            String movieId,
            String title,
            String genre,
            int minutes,
            String rating,
            String description,
            String color)
            throws RemoteException, CinemaException;

    void deleteMovie(String token, String movieId) throws RemoteException, CinemaException;

    Showtime addShowtime(
            String token,
            String movieId,
            String room,
            LocalDateTime startsAt,
            int rows,
            int columns)
            throws RemoteException, CinemaException;

    Showtime updateShowtime(
            String token,
            String showtimeId,
            String movieId,
            String room,
            LocalDateTime startsAt,
            int rows,
            int columns)
            throws RemoteException, CinemaException;

    void deleteShowtime(String token, String showtimeId) throws RemoteException, CinemaException;

    PricingConfig pricingConfig(String token) throws RemoteException, CinemaException;

    PricingConfig updatePricingConfig(String token, PricingConfig config)
            throws RemoteException, CinemaException;

    List<String> rooms(String token) throws RemoteException, CinemaException;

    List<String> addRoom(String token, String roomName) throws RemoteException, CinemaException;

    List<String> deleteRoom(String token, String roomName) throws RemoteException, CinemaException;

    List<Booking> allBookings(String token) throws RemoteException, CinemaException;

    Booking adminCancel(String token, String bookingId) throws RemoteException, CinemaException;
}
