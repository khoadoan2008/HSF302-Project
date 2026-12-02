package com.group7.evr.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.group7.evr.enums.BookingStatus;
import com.group7.evr.enums.converter.BookingStatusConverter;
import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "Booking")
@Data
public class Booking {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer bookingId;
    @ManyToOne
    @JoinColumn(name = "UserID")
    private User user;
    @ManyToOne
    @JoinColumn(name = "VehicleID")
    private Vehicle vehicle;
    @ManyToOne
    @JoinColumn(name = "StationID")
    private Station station;
    @ManyToOne
    @JoinColumn(name = "StaffID")
    private User staff;

    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm[:ss]")
    private LocalDateTime startTime;

    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm[:ss]")
    private LocalDateTime endTime;

    private BigDecimal totalPrice;

    @Column(name = "BookingStatus")
    @Convert(converter = BookingStatusConverter.class)
    private BookingStatus bookingStatus = BookingStatus.PENDING;
}
