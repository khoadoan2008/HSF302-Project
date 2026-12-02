package com.group7.evr.service;

import com.group7.evr.entity.Booking;
import com.group7.evr.entity.Model;
import com.group7.evr.entity.Station;
import com.group7.evr.entity.User;
import com.group7.evr.entity.Vehicle;
import com.group7.evr.enums.BookingStatus;
import com.group7.evr.enums.VehicleStatus;
import com.group7.evr.repository.BookingRepository;
import com.group7.evr.repository.ContractRepository;
import com.group7.evr.repository.IssueReportRepository;
import com.group7.evr.repository.StationRepository;
import com.group7.evr.repository.UserRepository;
import com.group7.evr.repository.VehicleRepository;
import com.group7.evr.service.impl.BookingServiceImpl;
import com.group7.evr.service.impl.VehicleServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookingServiceTimeBookingTest {

    private static final long BUFFER_MINUTES = BookingServiceImpl.TURNOVER_BUFFER_MINUTES;
    private static final DateTimeFormatter SLOT_FORMATTER = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    @Mock private BookingRepository bookingRepository;
    @Mock private VehicleRepository vehicleRepository;
    @Mock private UserService userService;
    @Mock private StationRepository stationRepository;
    @Mock private EmailService emailService;
    @Mock private ContractRepository contractRepository;
    @Mock private UserRepository userRepository;
    @Mock private IssueReportRepository issueReportRepository;
    @Mock private StationService stationService;

    private BookingServiceImpl bookingService;
    private VehicleServiceImpl vehicleService;

    @BeforeEach
    void setUp() {
        bookingService = new BookingServiceImpl(
                bookingRepository,
                vehicleRepository,
                userService,
                stationRepository,
                emailService,
                contractRepository
        );
        vehicleService = new VehicleServiceImpl(
                vehicleRepository,
                userRepository,
                issueReportRepository,
                userService,
                stationService
        );
    }

    private Vehicle buildVehicle(Integer vehicleId, VehicleStatus status, BigDecimal basePrice) {
        Station station = new Station();
        station.setStationId(1);
        station.setName("Chi Nhánh Hải Châu");

        Model model = new Model();
        model.setModelId(2);
        model.setModelName("VF 6");
        model.setBasePrice(basePrice);

        Vehicle vehicle = new Vehicle();
        vehicle.setVehicleId(vehicleId);
        vehicle.setStation(station);
        vehicle.setModel(model);
        vehicle.setStatus(status);
        return vehicle;
    }

    private User buildUser(Integer userId) {
        User user = new User();
        user.setUserId(userId);
        return user;
    }

    @Test
    void createBooking_succeeds_withBufferedCheckAndCalculatesPrice() {
        LocalDateTime start = LocalDateTime.now().plusDays(1).withMinute(0).withSecond(0).withNano(0);
        LocalDateTime end = start.plusHours(30); // 30 hours -> ceil(30/24) = 2 days

        Vehicle vehicle = buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("550000"));
        User customer = buildUser(8);

        Booking request = new Booking();
        request.setVehicle(vehicle);
        request.setStation(vehicle.getStation());
        request.setStartTime(start);
        request.setEndTime(end);

        when(vehicleRepository.findById(1)).thenReturn(Optional.of(vehicle));
        when(bookingRepository.findConflictingBookings(
                eq(1),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(end.plusMinutes(BUFFER_MINUTES)),
                anyCollection()))
                .thenReturn(Collections.emptyList());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> {
            Booking b = inv.getArgument(0);
            b.setBookingId(100);
            return b;
        });

        Booking result = bookingService.createBooking(request, customer);

        assertNotNull(result);
        assertEquals(new BigDecimal("1100000"), result.getTotalPrice());
        assertEquals(BookingStatus.PENDING, result.getBookingStatus());
        verify(bookingRepository).findConflictingBookings(
                eq(1),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(end.plusMinutes(BUFFER_MINUTES)),
                anyCollection());
        verify(emailService).sendBookingConfirmation(result);
    }

    @Test
    void createBooking_throws_whenStartTimeIsAfterOrEqualToEndTime() {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        Booking request = new Booking();
        request.setVehicle(buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("550000")));
        request.setStartTime(start);
        request.setEndTime(start);

        assertThrows(IllegalArgumentException.class, () -> bookingService.createBooking(request, buildUser(8)));
    }

    @Test
    void createBooking_throws_whenStartTimeIsInPast() {
        LocalDateTime start = LocalDateTime.now().minusHours(2);
        LocalDateTime end = LocalDateTime.now().plusHours(4);
        Booking request = new Booking();
        request.setVehicle(buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("550000")));
        request.setStartTime(start);
        request.setEndTime(end);

        assertThrows(IllegalArgumentException.class, () -> bookingService.createBooking(request, buildUser(8)));
    }

    @Test
    void createBooking_throws_whenVehicleIsUnderMaintenance() {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusHours(24);
        Vehicle maintenanceVehicle = buildVehicle(2, VehicleStatus.MAINTENANCE, new BigDecimal("550000"));

        Booking request = new Booking();
        request.setVehicle(maintenanceVehicle);
        request.setStation(maintenanceVehicle.getStation());
        request.setStartTime(start);
        request.setEndTime(end);

        when(vehicleRepository.findById(2)).thenReturn(Optional.of(maintenanceVehicle));

        assertThrows(IllegalStateException.class, () -> bookingService.createBooking(request, buildUser(8)));
    }

    @Test
    void createBooking_throwsDetailedMessage_whenTimeConflictOrBufferViolationExists() {
        LocalDateTime start = LocalDateTime.now().plusDays(1).withHour(10).withMinute(0).withSecond(0).withNano(0);
        LocalDateTime end = start.plusHours(4);
        Vehicle vehicle = buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("550000"));

        Booking existingConflict = new Booking();
        existingConflict.setBookingId(50);
        existingConflict.setStartTime(start.minusHours(2));
        existingConflict.setEndTime(start); // Ends right at 10:00 -> violates 30-min buffer!
        existingConflict.setBookingStatus(BookingStatus.CONFIRMED);

        Booking request = new Booking();
        request.setVehicle(vehicle);
        request.setStation(vehicle.getStation());
        request.setStartTime(start);
        request.setEndTime(end);

        when(vehicleRepository.findById(1)).thenReturn(Optional.of(vehicle));
        when(bookingRepository.findConflictingBookings(
                eq(1),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(end.plusMinutes(BUFFER_MINUTES)),
                anyCollection()))
                .thenReturn(List.of(existingConflict));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> bookingService.createBooking(request, buildUser(8))
        );

        assertTrue(ex.getMessage().contains("30 phút"));
        assertTrue(ex.getMessage().contains(existingConflict.getStartTime().format(SLOT_FORMATTER)));
        assertTrue(ex.getMessage().contains(existingConflict.getEndTime().format(SLOT_FORMATTER)));
    }

    @Test
    void modifyBooking_succeeds_excludesSelfWithBufferAndRecalculatesPrice() {
        LocalDateTime start = LocalDateTime.now().plusDays(2).withSecond(0).withNano(0);
        LocalDateTime originalEnd = start.plusHours(24);
        LocalDateTime newEnd = start.plusHours(48);

        Vehicle vehicle = buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("550000"));
        Booking existing = new Booking();
        existing.setBookingId(10);
        existing.setVehicle(vehicle);
        existing.setStation(vehicle.getStation());
        existing.setStartTime(start);
        existing.setEndTime(originalEnd);
        existing.setBookingStatus(BookingStatus.PENDING);
        existing.setTotalPrice(new BigDecimal("550000"));

        when(bookingRepository.findById(10)).thenReturn(Optional.of(existing));
        when(bookingRepository.findConflictingBookingsExcludingBooking(
                eq(1),
                eq(10),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(newEnd.plusMinutes(BUFFER_MINUTES)),
                anyCollection()))
                .thenReturn(Collections.emptyList());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

        Booking updates = new Booking();
        updates.setEndTime(newEnd);

        Booking modified = bookingService.modifyBooking(10, updates, buildUser(8));

        assertEquals(newEnd, modified.getEndTime());
        assertEquals(new BigDecimal("1100000"), modified.getTotalPrice());
        verify(bookingRepository).findConflictingBookingsExcludingBooking(
                eq(1),
                eq(10),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(newEnd.plusMinutes(BUFFER_MINUTES)),
                anyCollection());
    }

    @Test
    void modifyBooking_throwsDetailedMessage_whenConflictWithAnotherBookingExists() {
        LocalDateTime start = LocalDateTime.now().plusDays(2).withHour(8).withMinute(0).withSecond(0).withNano(0);
        LocalDateTime originalEnd = start.plusHours(24);
        LocalDateTime newEnd = start.plusHours(48);

        Vehicle vehicle = buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("550000"));
        Booking existing = new Booking();
        existing.setBookingId(10);
        existing.setVehicle(vehicle);
        existing.setStartTime(start);
        existing.setEndTime(originalEnd);
        existing.setBookingStatus(BookingStatus.PENDING);

        Booking otherBooking = new Booking();
        otherBooking.setBookingId(22);
        otherBooking.setStartTime(start.plusHours(30));
        otherBooking.setEndTime(start.plusHours(50));
        otherBooking.setBookingStatus(BookingStatus.CONFIRMED);

        when(bookingRepository.findById(10)).thenReturn(Optional.of(existing));
        when(bookingRepository.findConflictingBookingsExcludingBooking(
                eq(1),
                eq(10),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(newEnd.plusMinutes(BUFFER_MINUTES)),
                anyCollection()))
                .thenReturn(List.of(otherBooking));

        Booking updates = new Booking();
        updates.setEndTime(newEnd);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> bookingService.modifyBooking(10, updates, buildUser(8))
        );

        assertTrue(ex.getMessage().contains("30 phút"));
        assertTrue(ex.getMessage().contains(otherBooking.getStartTime().format(SLOT_FORMATTER)));
        assertTrue(ex.getMessage().contains(otherBooking.getEndTime().format(SLOT_FORMATTER)));
    }

    @Test
    void getAvailableVehicles_validatesTimeRangeAndAppliesBuffer() {
        LocalDateTime start = LocalDateTime.now().plusDays(1).withSecond(0).withNano(0);
        assertThrows(IllegalArgumentException.class, () -> vehicleService.getAvailableVehicles(1, start, start));

        LocalDateTime end = start.plusHours(12);
        Vehicle v = buildVehicle(1, VehicleStatus.AVAILABLE, new BigDecimal("450000"));
        when(vehicleRepository.findAvailableVehiclesForTimeRange(
                eq(1),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(end.plusMinutes(BUFFER_MINUTES)),
                eq(VehicleStatus.MAINTENANCE),
                anyCollection()))
                .thenReturn(List.of(v));

        List<Vehicle> available = vehicleService.getAvailableVehicles(1, start, end);
        assertEquals(1, available.size());
        assertSame(v, available.get(0));
        verify(vehicleRepository).findAvailableVehiclesForTimeRange(
                eq(1),
                eq(start.minusMinutes(BUFFER_MINUTES)),
                eq(end.plusMinutes(BUFFER_MINUTES)),
                eq(VehicleStatus.MAINTENANCE),
                anyCollection());
    }
}
