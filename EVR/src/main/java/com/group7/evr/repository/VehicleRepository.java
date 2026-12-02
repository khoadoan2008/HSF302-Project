package com.group7.evr.repository;

import com.group7.evr.entity.Vehicle;
import com.group7.evr.enums.BookingStatus;
import com.group7.evr.enums.VehicleStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface VehicleRepository extends JpaRepository<Vehicle, Integer> {
    List<Vehicle> findByStationStationIdAndStatus(Integer stationId, VehicleStatus status);
    List<Vehicle> findByStationStationId(Integer stationId);
    List<Vehicle> findByModelModelId(Integer modelId);
    List<Vehicle> findByBatteryLevelGreaterThanEqual(BigDecimal minBattery);
    List<Vehicle> findByStatus(VehicleStatus status);
    long countByStationStationId(Integer stationId);

    @Query("""
        SELECT v FROM Vehicle v
        WHERE v.station.stationId = :stationId
          AND v.status <> :excludedStatus
          AND NOT EXISTS (
              SELECT b FROM Booking b
              WHERE b.vehicle.vehicleId = v.vehicleId
                AND b.bookingStatus IN :activeStatuses
                AND b.startTime < :endTime
                AND b.endTime > :startTime
          )
    """)
    List<Vehicle> findAvailableVehiclesForTimeRange(
            @Param("stationId") Integer stationId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("excludedStatus") VehicleStatus excludedStatus,
            @Param("activeStatuses") Collection<BookingStatus> activeStatuses
    );
}
