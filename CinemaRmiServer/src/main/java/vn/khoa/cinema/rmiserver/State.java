package vn.khoa.cinema.rmiserver;

import vn.khoa.cinema.common.Models.*;

import java.io.Serializable;
import java.util.*;

/** Snapshot bất biến; chỉ thay snapshot hiện tại sau khi lưu file thành công. */
record State(
        Map<String, User> users,
        Map<String, Movie> movies,
        Map<String, Showtime> shows,
        Map<String, Booking> bookings,
        PricingConfig pricing,
        List<String> rooms,
        long revision)
        implements Serializable {
    State {
        users = Map.copyOf(users);
        movies = Map.copyOf(movies);
        shows = Map.copyOf(shows);
        bookings = Map.copyOf(bookings);
        pricing = pricing == null ? PricingConfig.defaultConfig() : pricing;
        rooms = (rooms == null || rooms.isEmpty()) ? vn.khoa.cinema.common.Models.ROOMS : List.copyOf(rooms);
    }

    State withUsers(Map<String, User> updated) {
        return new State(updated, movies, shows, bookings, pricing, rooms, revision);
    }

    State withMovies(Map<String, Movie> updated) {
        return new State(users, updated, shows, bookings, pricing, rooms, revision + 1);
    }

    State withShows(Map<String, Showtime> updated) {
        return new State(users, movies, updated, bookings, pricing, rooms, revision + 1);
    }

    State withBookings(Map<String, Booking> updated) {
        return new State(users, movies, shows, updated, pricing, rooms, revision + 1);
    }

    State withPricing(PricingConfig updated) {
        return new State(users, movies, shows, bookings, updated, rooms, revision + 1);
    }

    State withRooms(List<String> updated) {
        return new State(users, movies, shows, bookings, pricing, updated, revision + 1);
    }
}
