package com.shadulla.ticketbooking.service;

import com.shadulla.ticketbooking.entity.Booking;
import com.shadulla.ticketbooking.entity.Seat;
import com.shadulla.ticketbooking.entity.Show;
import com.shadulla.ticketbooking.repository.BookingRepository;
import com.shadulla.ticketbooking.repository.SeatRepository;
import com.shadulla.ticketbooking.repository.ShowRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
public class TicketService {

    private static final Duration HOLD_TTL = Duration.ofMinutes(2);
    private static final Duration LOCK_TTL = Duration.ofSeconds(10);

    // Deletes a Redis key only if its value matches ours (used for locks and holds)
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final ShowRepository shows;
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final StringRedisTemplate redisTemplate;
    private final BookingTxService bookingTx;

    public TicketService(ShowRepository shows, SeatRepository seats,
                         BookingRepository bookings, StringRedisTemplate redisTemplate,
                         BookingTxService bookingTx) {
        this.shows = shows;
        this.seats = seats;
        this.bookings = bookings;
        this.redisTemplate = redisTemplate;
        this.bookingTx = bookingTx;
    }

    // ---------- helpers ----------

    private String holdKey(Long showId, String seatNumber) {
        return "hold:show:" + showId + ":seat:" + seatNumber;
    }

    private String lockKey(Long showId, String seatNumber) {
        return "lock:show:" + showId + ":seat:" + seatNumber;
    }

    private void requireUser(String userName) {
        if (userName == null || userName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userName is required");
        }
    }

    // seat numbers that can be booked right now (not booked and not on hold)
    private List<String> freeSeatNumbers(Long showId) {
        List<Seat> allSeats = seats.findByShowIdOrderById(showId);
        if (allSeats.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found");
        }

        // step 1: keep only seats that are not booked
        List<Seat> notBooked = allSeats.stream()
                .filter(seat -> "AVAILABLE".equals(seat.getStatus()))
                .toList();

        List<String> freeNumbers = new ArrayList<>();

        if (!notBooked.isEmpty()) {
            // step 2: ask Redis about all hold keys in one single call
            List<String> keys = notBooked.stream()
                    .map(seat -> holdKey(showId, seat.getSeatNumber()))
                    .toList();
            List<String> holders = redisTemplate.opsForValue().multiGet(keys);

            // step 3: a seat is free when nobody holds it
            for (int i = 0; i < notBooked.size(); i++) {
                boolean heldBySomeone = holders != null && holders.get(i) != null;
                if (!heldBySomeone) {
                    freeNumbers.add(notBooked.get(i).getSeatNumber());
                }
            }
        }
        return freeNumbers;
    }

    // ---------- shows ----------

    @Transactional
    public Show createShow(String name, String venue, LocalDateTime showTime, int seatCount) {
        if (name == null || name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is required");
        }
        if (venue == null || venue.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Venue is required");
        }
        if (showTime == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Show time is required");
        }
        if (seatCount < 1 || seatCount > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Seat count must be between 1 and 500");
        }

        Show show = new Show();
        show.setName(name);
        show.setVenue(venue);
        show.setShowTime(showTime);
        show = shows.save(show);

        List<Seat> newSeats = new ArrayList<>();
        for (int i = 1; i <= seatCount; i++) {
            Seat seat = new Seat();
            seat.setShowId(show.getId());
            seat.setSeatNumber("S" + i);
            newSeats.add(seat);
        }
        seats.saveAll(newSeats);
        return show;
    }

    public List<Show> allShows() {
        return shows.findAll();
    }

    // change the name, venue and/or time of a show (send only what you want to change)
    @Transactional
    public Show updateShow(Long showId, String name, String venue, LocalDateTime showTime) {
        Show show = shows.findById(showId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found"));

        if (name == null && venue == null && showTime == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Send at least one of: name, venue, showTime");
        }

        if (name != null) {
            if (name.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name cannot be blank");
            }
            show.setName(name.trim());
        }

        if (venue != null) {
            if (venue.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Venue cannot be blank");
            }
            show.setVenue(venue.trim());
        }

        if (showTime != null) {
            if (!showTime.isAfter(LocalDateTime.now())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Show time must be in the future");
            }
            show.setShowTime(showTime);
        }

        return shows.save(show);
    }

    // details of one show with seat counts
    public Map<String, Object> showDetails(Long showId) {
        Show show = shows.findById(showId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found"));

        long total = seats.countByShowId(showId);
        long available = seats.countByShowIdAndStatus(showId, "AVAILABLE");

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("id", show.getId());
        details.put("name", show.getName());
        details.put("venue", show.getVenue());
        details.put("showTime", show.getShowTime());
        details.put("total", total);
        details.put("available", available);
        details.put("booked", total - available);
        return details;
    }

    // shows that have not happened yet, nearest first, optional name search
    public List<Show> upcomingShows(String name) {
        LocalDateTime now = LocalDateTime.now();
        String search = (name == null) ? "" : name.trim().toLowerCase();

        return shows.findAll().stream()
                .filter(show -> show.getShowTime() != null && show.getShowTime().isAfter(now))
                .filter(show -> search.isEmpty()
                        || (show.getName() != null && show.getName().toLowerCase().contains(search)))
                .sorted(Comparator.comparing(Show::getShowTime))
                .toList();
    }

    // delete a show and all its seats, but only if it has no bookings
    @Transactional
    public String deleteShow(Long showId) {
        Show show = shows.findById(showId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found"));

        if (!bookings.findByShowId(showId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This show has bookings. Cancel them first, then delete the show.");
        }

        // seats first, then the show itself (both in one transaction)
        seats.deleteAll(seats.findByShowIdOrderById(showId));
        shows.delete(show);

        return "Show '" + show.getName() + "' and its seats were deleted.";
    }

    public List<Seat> seatsOf(Long showId) {
        return seats.findByShowIdOrderById(showId);
    }

    // seats that can be booked right now (not booked and not on hold)
    public Map<String, Object> freeSeats(Long showId) {
        List<String> freeNumbers = freeSeatNumbers(showId);

        return Map.of(
                "showId", showId,
                "count", freeNumbers.size(),
                "freeSeats", freeNumbers);
    }

    // NEW: every seat of a show with its status: AVAILABLE, HELD or BOOKED
    public Map<String, Object> seatMap(Long showId) {
        List<Seat> allSeats = seats.findByShowIdOrderById(showId);
        if (allSeats.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found");
        }

        // ask Redis about all hold keys in one single call
        List<String> keys = allSeats.stream()
                .map(seat -> holdKey(showId, seat.getSeatNumber()))
                .toList();
        List<String> holders = redisTemplate.opsForValue().multiGet(keys);

        Map<String, String> seatStatuses = new LinkedHashMap<>();
        int available = 0;
        int held = 0;
        int booked = 0;

        for (int i = 0; i < allSeats.size(); i++) {
            Seat seat = allSeats.get(i);
            String status;

            if (!"AVAILABLE".equals(seat.getStatus())) {
                status = "BOOKED";
                booked++;
            } else if (holders != null && holders.get(i) != null) {
                status = "HELD";
                held++;
            } else {
                status = "AVAILABLE";
                available++;
            }
            seatStatuses.put(seat.getSeatNumber(), status);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("showId", showId);
        result.put("available", available);
        result.put("held", held);
        result.put("booked", booked);
        result.put("seats", seatStatuses);
        return result;
    }

    public List<Booking> bookingsOf(Long showId) {
        return bookings.findByShowId(showId);
    }

    // all bookings of one user, newest first
    public List<Booking> bookingsOfUser(String userName) {
        requireUser(userName);
        return bookings.findByUserNameOrderByBookedAtDesc(userName);
    }

    // details of one booking, with the name, venue and time of its show
    public Map<String, Object> bookingDetails(Long bookingId) {
        Booking booking = bookings.findById(bookingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found"));

        Show show = shows.findById(booking.getShowId()).orElse(null);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("bookingId", booking.getId());
        details.put("userName", booking.getUserName());
        details.put("seatNumber", booking.getSeatNumber());
        details.put("bookedAt", booking.getBookedAt());
        details.put("showId", booking.getShowId());
        details.put("showName", show == null ? null : show.getName());
        details.put("venue", show == null ? null : show.getVenue());
        details.put("showTime", show == null ? null : show.getShowTime());
        return details;
    }

    // a quick summary of the whole system
    public Map<String, Object> stats() {
        LocalDateTime now = LocalDateTime.now();

        List<Show> allShows = shows.findAll();
        long upcoming = allShows.stream()
                .filter(show -> show.getShowTime() != null && show.getShowTime().isAfter(now))
                .count();

        List<Booking> allBookings = bookings.findAll();

        // count bookings per show, then pick the show with the most
        Map<Long, Long> bookingsPerShow = allBookings.stream()
                .collect(Collectors.groupingBy(Booking::getShowId, Collectors.counting()));

        Map.Entry<Long, Long> top = bookingsPerShow.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .orElse(null);

        Map<String, Object> mostBooked = null;
        if (top != null) {
            String showName = shows.findById(top.getKey())
                    .map(Show::getName)
                    .orElse("(deleted show)");

            mostBooked = new LinkedHashMap<>();
            mostBooked.put("showId", top.getKey());
            mostBooked.put("name", showName);
            mostBooked.put("bookings", top.getValue());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalShows", allShows.size());
        result.put("upcomingShows", upcoming);
        result.put("totalBookings", allBookings.size());
        result.put("mostBookedShow", mostBooked);
        return result;
    }

    // ---------- 1. hold a seat (Redis, 2 minutes) ----------

    public String holdSeat(Long showId, String seatNumber, String userName) {
        requireUser(userName);
        String holdKey = holdKey(showId, seatNumber);

        Seat seat = seats.findByShowIdAndSeatNumber(showId, seatNumber)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Seat not found"));

        if (!"AVAILABLE".equals(seat.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Seat is already booked or unavailable");
        }

        Boolean success = redisTemplate.opsForValue().setIfAbsent(holdKey, userName, HOLD_TTL);

        if (Boolean.FALSE.equals(success)) {
            String holder = redisTemplate.opsForValue().get(holdKey);
            if (userName.equals(holder)) {
                // same user pressed hold again: just extend the time
                redisTemplate.expire(holdKey, HOLD_TTL);
                return "You already hold seat " + seatNumber + ". Hold extended for 2 minutes.";
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Seat is currently on temporary hold by another user.");
        }

        return "Seat " + seatNumber + " successfully held for 2 minutes. Please proceed to payment confirmation.";
    }

    // find the first free seat and hold it for this user (2 minutes)
    public Map<String, Object> holdAnySeat(Long showId, String userName) {
        requireUser(userName);

        // try the free seats one by one, in case someone else grabs a seat at the same moment
        for (String seatNumber : freeSeatNumbers(showId)) {
            String holdKey = holdKey(showId, seatNumber);

            Boolean held = redisTemplate.opsForValue().setIfAbsent(holdKey, userName, HOLD_TTL);
            if (!Boolean.TRUE.equals(held)) {
                continue; // someone else just took this seat, try the next one
            }

            // double check that the seat was not booked in the meantime
            boolean stillAvailable = seats.findByShowIdAndSeatNumber(showId, seatNumber)
                    .map(seat -> "AVAILABLE".equals(seat.getStatus()))
                    .orElse(false);
            if (!stillAvailable) {
                redisTemplate.delete(holdKey);
                continue;
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("showId", showId);
            result.put("seatNumber", seatNumber);
            result.put("heldBy", userName);
            result.put("secondsLeft", HOLD_TTL.toSeconds());
            result.put("message", "Seat " + seatNumber + " is held for you. Confirm it within 2 minutes.");
            return result;
        }

        throw new ResponseStatusException(HttpStatus.CONFLICT, "No free seats left in this show.");
    }

    // shows who holds a seat and how many seconds are left
    public Map<String, Object> holdStatus(Long showId, String seatNumber) {
        Seat seat = seats.findByShowIdAndSeatNumber(showId, seatNumber)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Seat not found"));

        String holdKey = holdKey(showId, seatNumber);
        String holder = redisTemplate.opsForValue().get(holdKey);

        // nobody is holding this seat
        if (holder == null) {
            return Map.of(
                    "seatNumber", seatNumber,
                    "seatStatus", seat.getStatus(),
                    "held", false);
        }

        // ask Redis how many seconds are left on the hold
        Long seconds = redisTemplate.getExpire(holdKey, TimeUnit.SECONDS);
        long secondsLeft = (seconds == null) ? 0L : Math.max(seconds, 0L);

        return Map.of(
                "seatNumber", seatNumber,
                "seatStatus", seat.getStatus(),
                "held", true,
                "heldBy", holder,
                "secondsLeft", secondsLeft);
    }

    // the person who holds a seat gives it back before the 2 minutes end
    public String releaseHold(Long showId, String seatNumber, String userName) {
        requireUser(userName);
        String holdKey = holdKey(showId, seatNumber);

        // Redis deletes the hold only if it belongs to this user (one safe step)
        Long deleted = redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(holdKey), userName);

        if (deleted != null && deleted == 1L) {
            return "Hold on seat " + seatNumber + " released. The seat is available again.";
        }

        // Nothing was deleted: find out why, to give a clear message
        String holder = redisTemplate.opsForValue().get(holdKey);
        if (holder == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "There is no active hold on this seat.");
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "This hold belongs to another user.");
    }

    // ---------- 2. confirm (finalize) a held seat ----------

    public Booking confirmBooking(Long showId, String seatNumber, String userName) {
        requireUser(userName);
        String holdKey = holdKey(showId, seatNumber);
        String heldBy = redisTemplate.opsForValue().get(holdKey);

        if (heldBy == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Seat hold has expired or was never placed.");
        }
        if (!heldBy.equals(userName)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This hold belongs to another user.");
        }

        // The transaction is committed when this call returns
        Booking booking = bookingTx.executeBooking(showId, seatNumber, userName);

        // Delete the hold only AFTER the booking is saved in MySQL
        redisTemplate.delete(holdKey);
        return booking;
    }

    // ---------- 3. direct booking with Redis lock ----------

    public Booking bookSeat(Long showId, String seatNumber, String userName) {
        requireUser(userName);

        // A seat held by someone else cannot be booked directly
        String holder = redisTemplate.opsForValue().get(holdKey(showId, seatNumber));
        if (holder != null && !holder.equals(userName)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Seat is currently on temporary hold by another user.");
        }

        String lockKey = lockKey(showId, seatNumber);
        String token = UUID.randomUUID().toString();

        Boolean isLocked = redisTemplate.opsForValue().setIfAbsent(lockKey, token, LOCK_TTL);
        if (Boolean.FALSE.equals(isLocked)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Seat is currently being booked by another user. Please try again.");
        }

        try {
            Booking booking = bookingTx.executeBooking(showId, seatNumber, userName);
            if (userName.equals(holder)) {
                redisTemplate.delete(holdKey(showId, seatNumber));
            }
            return booking;
        } finally {
            // release only our own lock
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), token);
        }
    }

    // ---------- cancel ----------

    @Transactional
    public void cancelBooking(Long bookingId, String userName) {
        requireUser(userName);

        Booking booking = bookings.findById(bookingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found"));

        if (!booking.getUserName().equals(userName)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only cancel your own booking.");
        }

        seats.findByShowIdAndSeatNumber(booking.getShowId(), booking.getSeatNumber())
                .ifPresent(seat -> {
                    seat.setStatus("AVAILABLE");
                    seat.setBookedBy(null);
                    seats.save(seat);
                });

        bookings.delete(booking);
    }

    // ---------- availability ----------

    public Map<String, Long> availability(Long showId) {
        long total = seats.countByShowId(showId);
        if (total == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found");
        }
        long available = seats.countByShowIdAndStatus(showId, "AVAILABLE");
        return Map.of("total", total, "available", available, "booked", total - available);
    }
}