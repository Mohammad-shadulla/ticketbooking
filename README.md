Ticket Booking System

A backend REST API for booking show tickets, built with Spring Boot, MySQL and Redis.

The main goal of this project: no seat can ever be sold twice, even when many users click the same seat at the same moment.

Features
Create shows with any number of seats
List all shows, or only upcoming shows (nearest first, with optional name search)
See which seats are free right now (not booked and not on hold)
Hold a seat for 2 minutes (Redis), then confirm it to finish the booking
Check hold status with a live countdown (seconds left)
Release a hold early (only the user who holds it)
Direct booking protected by a Redis lock
Cancel a booking (only the owner can cancel)
My bookings: all bookings of one user, newest first
Seat availability per show (total, available, booked)
Clean error responses (400, 403, 404, 409, 503)
Tech Stack
Part	Technology
Language	Java 21
Framework	Spring Boot 4.1.2 (Web, Data JPA, Data Redis, Validation)
Database	MySQL 8
Cache and locks	Redis (Memurai on Windows)
Build tool	Maven
Other	Lombok, JUnit 5
How Double Booking Is Prevented

The problem: if 20 users click the same seat at the same time, a simple "check, then save" can sell the seat more than once. In this project's first version, one seat was sold 3 times in a test.

The fix uses three layers of protection:

Redis lock: only one request at a time can enter the booking step for a seat. Each lock has a random token, so a slow request never deletes someone else's lock.
Database rules: a unique constraint on (show_id, seat_number) in bookings, and a @Version column on seats. Even if Redis fails, MySQL refuses the second booking.
Transaction: the seat update and the booking insert succeed or fail together.

Proof: DoubleBookingTest starts 20 users booking the same seat at once. Result: Success = 1, Failed = 19.

<!-- After adding a screenshot of the passing test to docs/test-result.png, remove this line's comment marks: ![Test result](docs/test-result.png) -->
Booking Flow
HOLD (2 min, Redis)  --->  CONFIRM (saved in MySQL)  --->  BOOKED
|
+--> RELEASE (give the seat back)   or   expires by itself after 2 minutes
API Endpoints

Base URL: http://localhost:8081/api/tickets

Method	URL	Description
POST	/shows?name=&venue=&showTime=&seatCount=	Create a show with seats S1...Sn
GET	/shows	List all shows
GET	/shows/upcoming?name=	Shows that have not happened yet, nearest first (name search is optional)
GET	/shows/{showId}/seats	List all seats of a show
| GET | `/shows/{showId}/seat-map` | Every seat with its status: AVAILABLE, HELD or BOOKED |
GET	/shows/{showId}/free-seats	Seats that can be booked right now (not booked, not on hold)
| POST | `/shows/{showId}/hold-any?userName=` | Automatically hold the first free seat for 2 minutes |
GET	/shows/{showId}/bookings	List bookings of a show
GET	/shows/{showId}/availability	Total, available and booked seats
| GET | `/shows/{showId}` | Details of one show with seat counts |
| DELETE | `/shows/{showId}` | Delete a show and its seats (only if it has no bookings) |
GET	/users/{userName}/bookings	All bookings of one user (newest first)
| GET | `/bookings/{bookingId}` | Details of one booking with the show name, venue and time |
| GET | `/stats` | Summary: total shows, upcoming shows, total bookings, most booked show |
POST	/hold?showId=&seatNumber=&userName=	Hold a seat for 2 minutes
GET	/hold-status?showId=&seatNumber=	Who holds the seat and seconds left
DELETE	/hold?showId=&seatNumber=&userName=	Release your hold
POST	/confirm?showId=&seatNumber=&userName=	Confirm a held seat (creates the booking)
POST	/book?showId=&seatNumber=&userName=	Book a seat directly (uses the Redis lock)
DELETE	/cancel/{bookingId}?userName=	Cancel your booking
Error codes
Code	Meaning
400	Missing or invalid input, or no active hold
403	The hold or booking belongs to another user
404	Show, seat or booking not found
409	Seat already booked, held, or just taken by someone else
503	Redis is not available
Example (PowerShell)
powershell
# Create a show with 20 seats
Invoke-RestMethod -Method Post "http://localhost:8081/api/tickets/shows?name=Concert&venue=Hyderabad%20Hall&showTime=2027-03-01T18:00:00&seatCount=20"

# See upcoming shows, then the free seats of show 1
Invoke-RestMethod "http://localhost:8081/api/tickets/shows/upcoming"
Invoke-RestMethod "http://localhost:8081/api/tickets/shows/1/free-seats"

# Hold seat S5, check the countdown, then confirm it
Invoke-RestMethod -Method Post "http://localhost:8081/api/tickets/hold?showId=1&seatNumber=S5&userName=Mohammad"
Invoke-RestMethod "http://localhost:8081/api/tickets/hold-status?showId=1&seatNumber=S5"
Invoke-RestMethod -Method Post "http://localhost:8081/api/tickets/confirm?showId=1&seatNumber=S5&userName=Mohammad"

# My bookings
Invoke-RestMethod "http://localhost:8081/api/tickets/users/Mohammad/bookings"
Getting Started
Requirements
Java 21
MySQL 8
Redis (on Windows you can use Memurai)
Setup
Create the database:
sql
CREATE DATABASE ticket_db;
Start MySQL and Redis (Redis runs on localhost:6379).
Create src/main/resources/application-local.properties (this file is ignored by git) and add your MySQL password:
properties
spring.datasource.password=your_mysql_password
Run the app:
mvnw.cmd spring-boot:run

The API starts on http://localhost:8081. Tables are created automatically.

Run the tests

MySQL and Redis must be running.

mvnw.cmd test
Project Structure
src/main/java/com/shadulla/ticketbooking
├── controller    REST endpoints (TicketController)
├── service       business logic (TicketService, BookingTxService)
├── repository    database access (Show, Seat, Booking)
├── entity        Show, Seat, Booking
└── exception     global error handling
Known Limitations
There is no login yet. The userName is passed in the request, so any caller can claim any name.
There is no real payment step. "Confirm" simply finishes the booking.
Seat status is stored as text (AVAILABLE or BOOKED) instead of an enum.
Roadmap
[ ] RabbitMQ: send booking confirmation messages asynchronously
[ ] Cancel history: keep cancelled bookings with a CANCELLED status
[ ] User login (JWT) instead of passing userName
[ ] Docker Compose for MySQL and Redis
Author

Mohammad Shadulla GitHub: Mohammad-shadulla