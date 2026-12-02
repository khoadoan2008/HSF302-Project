package com.group7.evr.service.impl;

import com.group7.evr.entity.Booking;
import com.group7.evr.entity.Station;
import com.group7.evr.entity.User;
import com.group7.evr.entity.Vehicle;
import com.group7.evr.enums.BookingStatus;
import com.group7.evr.enums.UserRole;
import com.group7.evr.enums.VehicleStatus;
import com.group7.evr.repository.BookingRepository;
import com.group7.evr.repository.ContractRepository;
import com.group7.evr.repository.StationRepository;
import com.group7.evr.repository.VehicleRepository;
import com.group7.evr.service.BookingService;
import com.group7.evr.service.EmailService;
import com.group7.evr.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingServiceImpl implements BookingService {
    public static final long TURNOVER_BUFFER_MINUTES = 30L;
    private static final DateTimeFormatter SLOT_FORMATTER =
            DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");
    private static final Set<BookingStatus> ACTIVE_STATUSES =
            Set.of(BookingStatus.PENDING, BookingStatus.CONFIRMED);
    private static final BigDecimal DEFAULT_BASE_PRICE = new BigDecimal("250000");

    private final BookingRepository bookingRepository;
    private final VehicleRepository vehicleRepository;
    private final UserService userService;
    private final StationRepository stationRepository;
    private final EmailService emailService;
    private final ContractRepository contractRepository;

    private String buildConflictMessage(List<Booking> conflicts) {
        if (conflicts == null || conflicts.isEmpty()) {
            return "Xe đã có lịch đặt trong khoảng thời gian này.";
        }
        Booking first = conflicts.get(0);
        String start = first.getStartTime() != null ? first.getStartTime().format(SLOT_FORMATTER) : "N/A";
        String end = first.getEndTime() != null ? first.getEndTime().format(SLOT_FORMATTER) : "N/A";
        return String.format(
                "Xe đã có lịch đặt trùng (bao gồm %d phút đệm bàn giao/sạc pin) với khung giờ %s - %s. Vui lòng chọn khung giờ khác.",
                TURNOVER_BUFFER_MINUTES, start, end
        );
    }

    private BigDecimal calculateRentalPrice(Vehicle vehicle, LocalDateTime start, LocalDateTime end) {
        BigDecimal basePrice = Optional.ofNullable(vehicle.getModel())
                .map(com.group7.evr.entity.Model::getBasePrice)
                .filter(price -> price.compareTo(BigDecimal.ZERO) > 0)
                .orElse(DEFAULT_BASE_PRICE);

        long minutes = Duration.between(start, end).toMinutes();
        long days = (long) Math.ceil(minutes / 1440.0);
        days = Math.max(days, 1L);
        return basePrice.multiply(BigDecimal.valueOf(days));
    }

    @Override
    public Booking createBooking(Booking booking, User user) {
        if (booking.getStartTime() == null || booking.getEndTime() == null) {
            throw new IllegalArgumentException("Thời gian nhận xe và trả xe không được để trống");
        }
        if (!booking.getStartTime().isBefore(booking.getEndTime())) {
            throw new IllegalArgumentException("Thời gian nhận xe phải trước thời gian trả xe");
        }
        if (booking.getStartTime().isBefore(LocalDateTime.now().minusMinutes(5))) {
            throw new IllegalArgumentException("Thời gian nhận xe không được nằm trong quá khứ");
        }
        if (booking.getVehicle() == null || booking.getVehicle().getVehicleId() == null) {
            throw new IllegalArgumentException("Vui lòng chọn xe cần đặt");
        }

        Vehicle vehicle = vehicleRepository.findById(booking.getVehicle().getVehicleId())
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy xe"));
        Station vehicleStation = vehicle.getStation();
        Station requestStation = booking.getStation();
        if (vehicleStation == null && (requestStation == null || requestStation.getStationId() == null)) {
            throw new IllegalArgumentException("Xe chưa được gán cho trạm nào");
        }
        if (vehicleStation != null && requestStation != null
                && requestStation.getStationId() != null
                && !vehicleStation.getStationId().equals(requestStation.getStationId())) {
            throw new IllegalArgumentException("Xe không thuộc trạm đã chọn");
        }
        Station resolvedStation = vehicleStation != null ? vehicleStation : requestStation;
        booking.setStation(resolvedStation);
        booking.setVehicle(vehicle);

        if (VehicleStatus.MAINTENANCE.equals(vehicle.getStatus())) {
            throw new IllegalStateException("Xe hiện đang trong quá trình bảo trì");
        }

        List<Booking> conflicts = bookingRepository.findConflictingBookings(
                vehicle.getVehicleId(),
                booking.getStartTime().minusMinutes(TURNOVER_BUFFER_MINUTES),
                booking.getEndTime().plusMinutes(TURNOVER_BUFFER_MINUTES),
                ACTIVE_STATUSES
        );

        if (!conflicts.isEmpty()) {
            throw new IllegalStateException(buildConflictMessage(conflicts));
        }

        booking.setUser(user);
        booking.setTotalPrice(calculateRentalPrice(vehicle, booking.getStartTime(), booking.getEndTime()));
        Integer stationId = booking.getStation() != null ? booking.getStation().getStationId() : null;
        if (stationId != null) {
            booking.setStaff(userService.getPrimaryStaffForStation(stationId));
        }
        booking.setBookingStatus(BookingStatus.PENDING);
        Booking savedBooking = bookingRepository.save(booking);
        userService.logAudit(user, "Created booking " + savedBooking.getBookingId());
        emailService.sendBookingConfirmation(savedBooking);
        return savedBooking;
    }

    @Override
    public Booking getBookingById(Integer bookingId) {
        return bookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found"));
    }

    @Override
    public Map<String, Object> getUserBookingsWithFilters(Integer userId, String status, String fromDate, String toDate, int page, int size) {
        List<Booking> allBookings = bookingRepository.findByUserUserId(userId);

        // Apply filters
        BookingStatus statusEnum = status != null ? BookingStatus.fromString(status) : null;

        List<Booking> filteredBookings = allBookings.stream()
                .filter(booking -> statusEnum == null || booking.getBookingStatus() == statusEnum)
                .filter(booking -> fromDate == null || (booking.getStartTime() != null && booking.getStartTime().toLocalDate().toString().compareTo(fromDate) >= 0))
                .filter(booking -> toDate == null || (booking.getStartTime() != null && booking.getStartTime().toLocalDate().toString().compareTo(toDate) <= 0))
                .toList();

        // Apply pagination
        int start = page * size;
        int end = Math.min(start + size, filteredBookings.size());
        List<Booking> paginatedBookings = start >= filteredBookings.size()
                ? Collections.emptyList()
                : filteredBookings.subList(start, end);

        Map<String, Object> response = new HashMap<>();
        response.put("bookings", paginatedBookings);
        response.put("totalCount", filteredBookings.size());
        response.put("page", page);
        response.put("size", size);
        response.put("totalPages", (int) Math.ceil((double) filteredBookings.size() / size));

        return response;
    }

    @Override
    public List<Map<String, Object>> getVehicleBookedSlots(Integer vehicleId) {
        List<Booking> bookings = bookingRepository
                .findByVehicleVehicleIdAndBookingStatusInOrderByStartTimeAsc(vehicleId, ACTIVE_STATUSES);

        return bookings.stream()
                .map(b -> {
                    Map<String, Object> slot = new HashMap<>();
                    slot.put("bookingId", b.getBookingId());
                    slot.put("startTime", b.getStartTime());
                    slot.put("endTime", b.getEndTime());
                    slot.put("status", b.getBookingStatus() != null ? b.getBookingStatus().name() : null);
                    return slot;
                })
                .collect(Collectors.toList());
    }

    @Override
    public Booking checkIn(Integer bookingId, User user, User staff) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();
        BookingStatus currentStatus = booking.getBookingStatus();
        if (BookingStatus.CONFIRMED.equals(currentStatus)) {
            return booking;
        }
        if (BookingStatus.COMPLETED.equals(currentStatus) || BookingStatus.CANCELLED.equals(currentStatus)) {
            throw new RuntimeException("Booking cannot be checked in with status " + currentStatus);
        }
        booking.setBookingStatus(BookingStatus.CONFIRMED);
        booking.setStaff(staff);
        Station station = booking.getStation();
        if (station != null) {
            Integer availableSlots = station.getAvailableSlots();
            int currentAvailable = availableSlots != null ? availableSlots : 0;
            if (currentAvailable <= 0) {
                throw new RuntimeException("No available slots remaining at station " + station.getStationId());
            }
            station.setAvailableSlots(currentAvailable - 1);
            stationRepository.save(station);
        }
        // Create contract, report, etc.
        userService.logAudit(user, "Checked in booking " + bookingId);
        return bookingRepository.save(booking);
    }

    @Override
    public Booking returnVehicle(Integer bookingId, User user, User staff, Double batteryLevel) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();
        BookingStatus currentStatus = booking.getBookingStatus();
        if (BookingStatus.COMPLETED.equals(currentStatus)) {
            return booking;
        }
        if (!BookingStatus.CONFIRMED.equals(currentStatus)) {
            throw new RuntimeException("Only confirmed bookings can be returned");
        }
        booking.setBookingStatus(BookingStatus.COMPLETED);
        Vehicle vehicle = booking.getVehicle();
        vehicle.setStatus(VehicleStatus.AVAILABLE);

        // Update battery level if provided
        if (batteryLevel != null) {
            if (batteryLevel < 0 || batteryLevel > 100) {
                throw new RuntimeException("Battery level must be between 0 and 100");
            }
            vehicle.setBatteryLevel(java.math.BigDecimal.valueOf(batteryLevel));
        }

        vehicleRepository.save(vehicle);
        contractRepository.findByBookingBookingId(bookingId).ifPresent(contract -> {
            contract.setStatus(com.group7.evr.enums.ContractStatus.COMPLETED);
            contractRepository.save(contract);
        });
        Station station = booking.getStation();
        if (station != null) {
            Integer availableSlots = station.getAvailableSlots();
            Integer totalSlots = station.getTotalSlots();
            int currentAvailable = availableSlots != null ? availableSlots : 0;
            int nextAvailable = currentAvailable + 1;
            if (totalSlots != null && nextAvailable > totalSlots) {
                nextAvailable = totalSlots;
            }
            station.setAvailableSlots(nextAvailable);
            stationRepository.save(station);
        }
        userService.logAudit(user, "Returned vehicle for booking " + bookingId + (batteryLevel != null ? " with battery level " + batteryLevel + "%" : ""));
        return bookingRepository.save(booking);
    }

    @Override
    public List<Booking> getUserHistory(Integer userId) {
        return bookingRepository.findByUserUserId(userId);
    }

    @Override
    public List<Booking> getCheckInQueue(Integer staffId) {
        return getBookingsForStaff(staffId, List.of(BookingStatus.PENDING, BookingStatus.DENIED));
    }

    @Override
    public List<Booking> getReturnQueue(Integer staffId) {
        return getBookingsForStaff(staffId, List.of(BookingStatus.CONFIRMED));
    }

    @Override
    public List<Booking> getStaffContracts(Integer staffId) {
        User staff = userService.getUserById(staffId);
        if (!UserRole.STAFF.equals(staff.getRole())) {
            throw new RuntimeException("User is not a staff member");
        }
        if (staff.getStation() == null || staff.getStation().getStationId() == null) {
            throw new RuntimeException("Staff is not assigned to a station");
        }
        // Get all bookings for the staff's station (all statuses except cancelled)
        return bookingRepository.findByStationStationId(staff.getStation().getStationId())
                .stream()
                .filter(booking -> !BookingStatus.CANCELLED.equals(booking.getBookingStatus()))
                .collect(java.util.stream.Collectors.toList());
    }

    private List<Booking> getBookingsForStaff(Integer staffId, List<BookingStatus> statuses) {
        User staff = userService.getUserById(staffId);
        if (!UserRole.STAFF.equals(staff.getRole())) {
            throw new RuntimeException("User is not a staff member");
        }
        if (staff.getStation() == null || staff.getStation().getStationId() == null) {
            throw new RuntimeException("Staff is not assigned to a station");
        }

        if (statuses == null || statuses.isEmpty()) {
            statuses = Arrays.asList(BookingStatus.values());
        }
        return bookingRepository.findByStationStationIdAndBookingStatusIn(
                staff.getStation().getStationId(),
                statuses
        );
    }

    @Override
    public Map<String, Object> getUserAnalytics(Integer userId) {
        List<Booking> bookings = getUserHistory(userId);
        BigDecimal totalCost = bookings.stream().map(Booking::getTotalPrice).reduce(BigDecimal.ZERO, BigDecimal::add);
        long count = bookings.size();
        Map<String, Object> stats = new HashMap<>();
        stats.put("totalBookings", count);
        stats.put("totalCost", totalCost);
        return stats;
    }

    @Override
    public Map<String, Object> getAdvancedUserAnalytics(Integer userId) {
        List<Booking> bookings = getUserHistory(userId);

        // Peak/Off-peak analysis
        Map<String, Long> peakHours = bookings.stream()
                .filter(booking -> booking.getStartTime() != null)
                .collect(Collectors.groupingBy(
                        booking -> {
                            int hour = booking.getStartTime().getHour();
                            return (hour >= 7 && hour <= 9) || (hour >= 17 && hour <= 19) ? "Peak" : "Off-Peak";
                        },
                        Collectors.counting()
                ));

        // Distance analysis (mock - would need actual distance calculation)
        BigDecimal totalDistance = bookings.stream()
                .map(booking -> booking.getVehicle().getMileage() != null ? booking.getVehicle().getMileage() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Spending categories
        Map<String, BigDecimal> spendingCategories = new HashMap<>();
        spendingCategories.put("rental", bookings.stream()
                .map(Booking::getTotalPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        spendingCategories.put("fees", BigDecimal.ZERO); // Would calculate from actual fees

        Map<String, Object> analytics = new HashMap<>();
        analytics.put("peakHours", peakHours);
        analytics.put("totalDistance", totalDistance);
        analytics.put("spendingCategories", spendingCategories);
        analytics.put("totalBookings", bookings.size());

        return analytics;
    }

    @Override
    public Booking modifyBooking(Integer bookingId, Booking updates, User actor) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy booking"));
        if (BookingStatus.COMPLETED.equals(booking.getBookingStatus()) || BookingStatus.CANCELLED.equals(booking.getBookingStatus())) {
            throw new IllegalStateException("Không thể chỉnh sửa booking ở trạng thái hiện tại");
        }

        LocalDateTime newStart = updates.getStartTime() != null ? updates.getStartTime() : booking.getStartTime();
        LocalDateTime newEnd = updates.getEndTime() != null ? updates.getEndTime() : booking.getEndTime();

        if (newStart == null || newEnd == null) {
            throw new IllegalArgumentException("Thời gian nhận xe và trả xe không được để trống");
        }
        if (!newStart.isBefore(newEnd)) {
            throw new IllegalArgumentException("Thời gian nhận xe phải trước thời gian trả xe");
        }

        Vehicle targetVehicle = booking.getVehicle();
        if (updates.getVehicle() != null && updates.getVehicle().getVehicleId() != null
                && !updates.getVehicle().getVehicleId().equals(booking.getVehicle().getVehicleId())) {
            targetVehicle = vehicleRepository.findById(updates.getVehicle().getVehicleId())
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy xe"));
        }

        if (VehicleStatus.MAINTENANCE.equals(targetVehicle.getStatus())) {
            throw new IllegalStateException("Xe hiện đang trong quá trình bảo trì");
        }

        List<Booking> conflicts = bookingRepository.findConflictingBookingsExcludingBooking(
                targetVehicle.getVehicleId(),
                bookingId,
                newStart.minusMinutes(TURNOVER_BUFFER_MINUTES),
                newEnd.plusMinutes(TURNOVER_BUFFER_MINUTES),
                ACTIVE_STATUSES
        );
        if (!conflicts.isEmpty()) {
            throw new IllegalStateException(buildConflictMessage(conflicts));
        }

        booking.setStartTime(newStart);
        booking.setEndTime(newEnd);
        booking.setVehicle(targetVehicle);
        booking.setTotalPrice(calculateRentalPrice(targetVehicle, newStart, newEnd));
        userService.logAudit(actor, "Modified booking " + bookingId);
        return bookingRepository.save(booking);
    }

    @Override
    public Booking cancelBooking(Integer bookingId, User actor) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();
        if (BookingStatus.COMPLETED.equals(booking.getBookingStatus()) || BookingStatus.CANCELLED.equals(booking.getBookingStatus())) {
            return booking; // idempotent
        }
        booking.setBookingStatus(BookingStatus.CANCELLED);
        userService.logAudit(actor, "Cancelled booking " + bookingId);
        return bookingRepository.save(booking);
    }

    @Override
    public Booking denyBooking(Integer bookingId, User staff, String reason) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();
        BookingStatus currentStatus = booking.getBookingStatus();

        if (BookingStatus.COMPLETED.equals(currentStatus) || BookingStatus.CANCELLED.equals(currentStatus)
                || BookingStatus.DENIED.equals(currentStatus) || BookingStatus.CONFIRMED.equals(currentStatus)) {
            throw new RuntimeException("Booking cannot be denied in current status: " + currentStatus);
        }

        // Verify staff has permission (staff should be assigned to the station)
        if (staff.getStation() == null || booking.getStation() == null
                || !staff.getStation().getStationId().equals(booking.getStation().getStationId())) {
            throw new RuntimeException("Staff is not authorized to deny this booking");
        }

        booking.setBookingStatus(BookingStatus.DENIED);
        booking.setStaff(staff);

        userService.logAudit(staff, "Denied booking " + bookingId + (reason != null ? ": " + reason : ""));
        Booking savedBooking = bookingRepository.save(booking);

        // Send denial notification email
        emailService.sendBookingDenial(savedBooking, reason);

        return savedBooking;
    }

    @Override
    public Map<String, Object> getStaffContractsWithDetails(Integer staffId) {
        List<Booking> bookings = getStaffContracts(staffId);

        // Load contracts for each booking
        List<Map<String, Object>> contractsData = new ArrayList<>();
        for (Booking booking : bookings) {
            Map<String, Object> bookingData = new HashMap<>();
            bookingData.put("booking", booking);

            // Find contract for this booking
            contractRepository.findByBookingBookingId(booking.getBookingId())
                    .ifPresent(contract -> {
                        Map<String, Object> contractData = new HashMap<>();
                        contractData.put("contractId", contract.getContractId());
                        contractData.put("renterSignature", contract.getRenterSignature());
                        contractData.put("staffSignature", contract.getStaffSignature());
                        contractData.put("signedAt", contract.getSignedAt());
                        contractData.put("status", contract.getStatus() != null ? contract.getStatus().toString() : null);
                        bookingData.put("contract", contractData);
                    });

            contractsData.add(bookingData);
        }

        Map<String, Object> response = new HashMap<>();
        response.put("contracts", contractsData);
        return response;
    }

    @Override
    public Map<String, Object> settleBooking(Integer bookingId, User actor) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();

        BigDecimal basePrice = booking.getTotalPrice() != null ? booking.getTotalPrice() : BigDecimal.ZERO;
        BigDecimal lateFee = calculateLateFee(booking);
        BigDecimal damageFee = calculateDamageFee(booking);
        BigDecimal energyFee = calculateEnergyFee(booking);

        BigDecimal extraFees = lateFee.add(damageFee).add(energyFee);
        BigDecimal total = basePrice.add(extraFees);

        Map<String, Object> settlement = new HashMap<>();
        settlement.put("basePrice", basePrice);
        settlement.put("lateFee", lateFee);
        settlement.put("damageFee", damageFee);
        settlement.put("energyFee", energyFee);
        settlement.put("extraFees", extraFees);
        settlement.put("total", total);

        userService.logAudit(actor, "Settled booking " + bookingId + " with total: " + total);
        return settlement;
    }

    private BigDecimal calculateLateFee(Booking booking) {
        // Mock calculation - would use actual time differences
        return BigDecimal.ZERO;
    }

    private BigDecimal calculateDamageFee(Booking booking) {
        // Mock calculation - would check vehicle condition reports
        return BigDecimal.ZERO;
    }

    private BigDecimal calculateEnergyFee(Booking booking) {
        // Mock calculation - would check battery usage
        return BigDecimal.ZERO;
    }
}

