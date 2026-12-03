package vn.khoa.cinema.common;

import vn.khoa.cinema.common.Models.*;

import java.rmi.*;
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
}
