package com.group7.evr.repository;

import com.group7.evr.entity.Booking;
import com.group7.evr.enums.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface BookingRepository extends JpaRepository<Booking, Integer> {
    List<Booking> findByUserUserId(Integer userId);
    List<Booking> findByStationStationIdAndBookingStatusIn(Integer stationId, List<BookingStatus> statuses);
    List<Booking> findByStationStationId(Integer stationId);
    List<Booking> findByBookingStatus(BookingStatus status);
    List<Booking> findByVehicleVehicleId(Integer vehicleId);
    List<Booking> findByStaffUserId(Integer staffId);

    @Query("""
        SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END
        FROM Booking b
        WHERE b.vehicle.vehicleId = :vehicleId
          AND b.bookingStatus IN :statuses
          AND b.startTime < :endTime
          AND b.endTime > :startTime
    """)
    boolean existsConflict(
            @Param("vehicleId") Integer vehicleId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("statuses") Collection<BookingStatus> statuses
    );

    @Query("""
        SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END
        FROM Booking b
        WHERE b.vehicle.vehicleId = :vehicleId
          AND b.bookingId <> :excludeBookingId
          AND b.bookingStatus IN :statuses
          AND b.startTime < :endTime
          AND b.endTime > :startTime
    """)
    boolean existsConflictExcludingBooking(
            @Param("vehicleId") Integer vehicleId,
            @Param("excludeBookingId") Integer excludeBookingId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("statuses") Collection<BookingStatus> statuses
    );

    List<Booking> findByVehicleVehicleIdAndBookingStatusInOrderByStartTimeAsc(
            Integer vehicleId,
            Collection<BookingStatus> statuses
    );

    @Query("""
        SELECT b
        FROM Booking b
        WHERE b.vehicle.vehicleId = :vehicleId
          AND b.bookingStatus IN :statuses
          AND b.startTime < :endTime
          AND b.endTime > :startTime
        ORDER BY b.startTime ASC
    """)
    List<Booking> findConflictingBookings(
            @Param("vehicleId") Integer vehicleId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("statuses") Collection<BookingStatus> statuses
    );

    @Query("""
        SELECT b
        FROM Booking b
        WHERE b.vehicle.vehicleId = :vehicleId
          AND b.bookingId <> :excludeBookingId
          AND b.bookingStatus IN :statuses
          AND b.startTime < :endTime
          AND b.endTime > :startTime
        ORDER BY b.startTime ASC
    """)
    List<Booking> findConflictingBookingsExcludingBooking(
            @Param("vehicleId") Integer vehicleId,
            @Param("excludeBookingId") Integer excludeBookingId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("statuses") Collection<BookingStatus> statuses
    );
}
