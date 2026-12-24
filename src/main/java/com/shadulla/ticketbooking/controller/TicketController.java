package com.shadulla.ticketbooking.controller;

import com.shadulla.ticketbooking.entity.Booking;
import com.shadulla.ticketbooking.entity.Seat;
import com.shadulla.ticketbooking.entity.Show;
import com.shadulla.ticketbooking.service.TicketService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tickets")
public class TicketController {

    private final TicketService ticketService;

    public TicketController(TicketService ticketService) {
        this.ticketService = ticketService;
    }

    @PostMapping("/shows")
    public ResponseEntity<Show> createShow(@RequestParam String name,
                                           @RequestParam String venue,
                                           @RequestParam LocalDateTime showTime,
                                           @RequestParam int seatCount) {
        return ResponseEntity.ok(ticketService.createShow(name, venue, showTime, seatCount));
    }

    @GetMapping("/shows")
    public ResponseEntity<List<Show>> allShows() {
        return ResponseEntity.ok(ticketService.allShows());
    }

    // details of one show with seat counts
    @GetMapping("/shows/{showId}")
    public ResponseEntity<Map<String, Object>> showDetails(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.showDetails(showId));
    }

    // change the name, venue and/or time of a show (send only what you want to change)
    @PatchMapping("/shows/{showId}")
    public ResponseEntity<Show> updateShow(@PathVariable Long showId,
                                           @RequestParam(required = false) String name,
                                           @RequestParam(required = false) String venue,
                                           @RequestParam(required = false) LocalDateTime showTime) {
        return ResponseEntity.ok(ticketService.updateShow(showId, name, venue, showTime));
    }

    // shows that have not happened yet, nearest first (optional ?name=...)
    @GetMapping("/shows/upcoming")
    public ResponseEntity<List<Show>> upcomingShows(@RequestParam(required = false) String name) {
        return ResponseEntity.ok(ticketService.upcomingShows(name));
    }

    // delete a show and its seats (only if it has no bookings)
    @DeleteMapping("/shows/{showId}")
    public ResponseEntity<String> deleteShow(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.deleteShow(showId));
    }

    @GetMapping("/shows/{showId}/seats")
    public ResponseEntity<List<Seat>> seatsOf(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.seatsOf(showId));
    }

    // NEW: every seat of a show with its status: AVAILABLE, HELD or BOOKED
    @GetMapping("/shows/{showId}/seat-map")
    public ResponseEntity<Map<String, Object>> seatMap(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.seatMap(showId));
    }

    // seats that can be booked right now (not booked, not on hold)
    @GetMapping("/shows/{showId}/free-seats")
    public ResponseEntity<Map<String, Object>> freeSeats(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.freeSeats(showId));
    }

    // hold the first free seat of a show for this user (2 minutes)
    @PostMapping("/shows/{showId}/hold-any")
    public ResponseEntity<Map<String, Object>> holdAnySeat(@PathVariable Long showId,
                                                           @RequestParam String userName) {
        return ResponseEntity.ok(ticketService.holdAnySeat(showId, userName));
    }

    @GetMapping("/shows/{showId}/bookings")
    public ResponseEntity<List<Booking>> bookingsOf(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.bookingsOf(showId));
    }

    // all bookings of one user
    @GetMapping("/users/{userName}/bookings")
    public ResponseEntity<List<Booking>> bookingsOfUser(@PathVariable String userName) {
        return ResponseEntity.ok(ticketService.bookingsOfUser(userName));
    }

    // details of one booking, with the name, venue and time of its show
    @GetMapping("/bookings/{bookingId}")
    public ResponseEntity<Map<String, Object>> bookingDetails(@PathVariable Long bookingId) {
        return ResponseEntity.ok(ticketService.bookingDetails(bookingId));
    }

    // a quick summary of the whole system
    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok(ticketService.stats());
    }

    @GetMapping("/shows/{showId}/availability")
    public ResponseEntity<Map<String, Long>> availability(@PathVariable Long showId) {
        return ResponseEntity.ok(ticketService.availability(showId));
    }

    @PostMapping("/hold")
    public ResponseEntity<String> holdSeat(@RequestParam Long showId,
                                           @RequestParam String seatNumber,
                                           @RequestParam String userName) {
        return ResponseEntity.ok(ticketService.holdSeat(showId, seatNumber, userName));
    }

    // who holds this seat and how many seconds are left
    @GetMapping("/hold-status")
    public ResponseEntity<Map<String, Object>> holdStatus(@RequestParam Long showId,
                                                          @RequestParam String seatNumber) {
        return ResponseEntity.ok(ticketService.holdStatus(showId, seatNumber));
    }

    // give a held seat back before the 2 minutes end
    @DeleteMapping("/hold")
    public ResponseEntity<String> releaseHold(@RequestParam Long showId,
                                              @RequestParam String seatNumber,
                                              @RequestParam String userName) {
        return ResponseEntity.ok(ticketService.releaseHold(showId, seatNumber, userName));
    }

    @PostMapping("/confirm")
    public ResponseEntity<Booking> confirmBooking(@RequestParam Long showId,
                                                  @RequestParam String seatNumber,
                                                  @RequestParam String userName) {
        return ResponseEntity.ok(ticketService.confirmBooking(showId, seatNumber, userName));
    }

    @PostMapping("/book")
    public ResponseEntity<Booking> bookSeat(@RequestParam Long showId,
                                            @RequestParam String seatNumber,
                                            @RequestParam String userName) {
        return ResponseEntity.ok(ticketService.bookSeat(showId, seatNumber, userName));
    }

    // userName is required: only the owner can cancel
    @DeleteMapping("/cancel/{bookingId}")
    public ResponseEntity<String> cancelBooking(@PathVariable Long bookingId,
                                                @RequestParam String userName) {
        ticketService.cancelBooking(bookingId, userName);
        return ResponseEntity.ok("Booking canceled successfully and seat is now available.");
    }
}