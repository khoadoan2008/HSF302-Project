package com.group7.evr.service.impl;

import com.group7.evr.entity.*;
import com.group7.evr.enums.*;
import com.group7.evr.repository.*;
import com.group7.evr.service.StationStaffService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class StationStaffServiceImpl implements StationStaffService {
    @Autowired
    private VehicleRepository vehicleRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private BookingRepository bookingRepository;
    @Autowired
    private ContractRepository contractRepository;
    @Autowired
    private VehicleConditionReportRepository reportRepository;
    /* @Autowired
    private PaymentRepository paymentRepository; */
    @Autowired
    private ComplaintRepository complaintRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;
    @Autowired
    private MaintenanceRepository maintenanceRepository;

    private final String uploadDir = "uploads/reports/"; // Configure properly (e.g., use S3 in production)

    @Override
    public List<Vehicle> getVehiclesByStatus(Integer staffId, String status) {
        User staff = userRepository.findById(staffId)
                .orElseThrow(() -> new RuntimeException("Staff not found"));
        Integer stationId = staff.getStation() != null ? staff.getStation().getStationId() : null;
        if (stationId == null) {
            throw new RuntimeException("Staff not assigned to a station");
        }
        if ("Booked".equalsIgnoreCase(status)) {
            // Get vehicles with Pending or Confirmed bookings
            List<Booking> bookings = bookingRepository.findByStationStationIdAndBookingStatusIn(
                    stationId, List.of(BookingStatus.PENDING, BookingStatus.CONFIRMED));
            return bookings.stream()
                    .map(Booking::getVehicle)
                    .distinct()
                    .toList();
        }
        // Map string to enum for repository
        VehicleStatus enumStatus = VehicleStatus.valueOf(status.toUpperCase());
        return vehicleRepository.findByStationStationIdAndStatus(stationId, enumStatus);
    }

    @Override
    public VehicleConditionReport createHandoverReport(Integer staffId, Integer contractId, Integer vehicleId,
                                                       BigDecimal battery, String damageDescription, MultipartFile[] photos,
                                                       String reportType) throws IOException {
        if (battery == null || battery.compareTo(BigDecimal.ZERO) < 0 || battery.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("Mức pin phải nằm trong khoảng từ 0 đến 100%");
        }
        if (reportType == null || reportType.trim().isEmpty()) {
            throw new IllegalArgumentException("Loại biên bản bàn giao không được để trống");
        }

        ReportType parsedReportType = switch (reportType.trim().toUpperCase()) {
            case "PRE_RENTAL", "CHECK_IN" -> ReportType.PRE_RENTAL;
            case "POST_RENTAL", "CHECK_OUT" -> ReportType.POST_RENTAL;
            default -> throw new IllegalArgumentException("Loại biên bản không hợp lệ: " + reportType + " (chỉ hỗ trợ PRE_RENTAL hoặc POST_RENTAL)");
        };

        User staff = userRepository.findById(staffId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy nhân viên"));
        Contract contract = contractRepository.findById(contractId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy hợp đồng #" + contractId));
        Vehicle vehicle = vehicleRepository.findById(vehicleId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy xe #" + vehicleId));

        if (staff.getStation() == null || vehicle.getStation() == null
                || !vehicle.getStation().getStationId().equals(staff.getStation().getStationId())) {
            throw new IllegalStateException("Nhân viên không thuộc trạm quản lý xe này");
        }

        if (contract.getBooking() != null && contract.getBooking().getVehicle() != null
                && !contract.getBooking().getVehicle().getVehicleId().equals(vehicleId)) {
            throw new IllegalArgumentException("Xe bàn giao không khớp với xe trong hợp đồng");
        }

        VehicleConditionReport report = new VehicleConditionReport();
        report.setContract(contract);
        report.setVehicle(vehicle);
        report.setStaff(staff);
        report.setReportTime(LocalDateTime.now());
        report.setBattery(battery);
        report.setDamageDescription(damageDescription);
        if (photos != null && photos.length > 0) {
            StringBuilder photoUrls = new StringBuilder();
            for (MultipartFile photo : photos) {
                if (photo != null && !photo.isEmpty()) {
                    String fileName = saveFile(photo);
                    if (photoUrls.length() > 0) photoUrls.append(",");
                    photoUrls.append(fileName);
                }
            }
            report.setPhotos(photoUrls.toString());
        }
        report.setReportType(parsedReportType);

        vehicle.setBatteryLevel(battery);
        vehicleRepository.save(vehicle);

        VehicleConditionReport savedReport = reportRepository.save(report);
        logAudit(staff, "Created " + parsedReportType + " report for contract " + contractId);
        return savedReport;
    }

    @Override
    public List<VehicleConditionReport> getHandoverReportsByContract(Integer contractId) {
        return reportRepository.findByContractContractIdOrderByReportTimeAsc(contractId);
    }

    @Override
    public Contract signContract(Integer staffId, Integer bookingId, String renterSignature, String staffSignature) {
        if (renterSignature == null || renterSignature.trim().isEmpty()
                || staffSignature == null || staffSignature.trim().isEmpty()) {
            throw new IllegalArgumentException("Chữ ký khách hàng và chữ ký nhân viên không được để trống");
        }

        User staff = userRepository.findById(staffId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy nhân viên"));
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy booking #" + bookingId));

        if (staff.getStation() == null || booking.getStation() == null
                || !booking.getStation().getStationId().equals(staff.getStation().getStationId())) {
            throw new IllegalStateException("Nhân viên không thuộc trạm của booking này");
        }

        if (BookingStatus.CANCELLED.equals(booking.getBookingStatus())
                || BookingStatus.DENIED.equals(booking.getBookingStatus())) {
            throw new IllegalStateException("Không thể ký hợp đồng cho booking đã hủy hoặc bị từ chối");
        }

        Contract contract = contractRepository.findByBookingBookingId(bookingId).orElseGet(Contract::new);
        if (contract.getContractId() != null && ContractStatus.COMPLETED.equals(contract.getStatus())) {
            throw new IllegalStateException("Hợp đồng đã hoàn tất, không thể ký lại");
        }

        contract.setBooking(booking);
        contract.setRenterSignature(renterSignature.trim());
        contract.setStaffSignature(staffSignature.trim());
        contract.setSignedAt(LocalDateTime.now());
        contract.setStatus(ContractStatus.ACTIVE);

        Contract savedContract = contractRepository.save(contract);
        logAudit(staff, "Signed contract " + savedContract.getContractId() + " for booking " + bookingId);
        return savedContract;
    }

    @Override
    public User verifyCustomer(Integer staffId, Integer userId) {
        User staff = userRepository.findById(staffId)
                .orElseThrow(() -> new RuntimeException("Staff not found"));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("Customer not found"));

        // Logic for verification (e.g., check personalIdImage, licenseImage)
        // Assume verification sets status to Active
        user.setStatus(UserStatus.ACTIVE);
        User updatedUser = userRepository.save(user);
        logAudit(staff, "Verified customer " + userId);
        return updatedUser;
    }


    @Override
    public Vehicle updateVehicleStatus(Integer staffId, Integer vehicleId, BigDecimal batteryLevel, BigDecimal mileage, String status) {
        User staff = userRepository.findById(staffId)
                .orElseThrow(() -> new RuntimeException("Staff not found"));
        Vehicle vehicle = vehicleRepository.findById(vehicleId)
                .orElseThrow(() -> new RuntimeException("Vehicle not found"));

        // Validate staff's station
        if (!vehicle.getStation().getStationId().equals(staff.getStation().getStationId())) {
            throw new RuntimeException("Unauthorized station");
        }

        vehicle.setBatteryLevel(batteryLevel);
        vehicle.setMileage(mileage);
        vehicle.setStatus(VehicleStatus.valueOf(status.toUpperCase())); // Convert string to enum
        Vehicle updatedVehicle = vehicleRepository.save(vehicle);
        logAudit(staff, "Updated vehicle " + vehicleId + " status to " + status);
        return updatedVehicle;
    }

    @Override
    public Complaint reportVehicleIssue(Integer staffId, Integer vehicleId, String issueDescription) {
        User staff = userRepository.findById(staffId)
                .orElseThrow(() -> new RuntimeException("Staff not found"));
        Vehicle vehicle = vehicleRepository.findById(vehicleId)
                .orElseThrow(() -> new RuntimeException("Vehicle not found"));

        // Validate staff's station
        if (!vehicle.getStation().getStationId().equals(staff.getStation().getStationId())) {
            throw new RuntimeException("Unauthorized station");
        }

        Complaint complaint = new Complaint();
        complaint.setContract(null); // No contract for maintenance issues
        complaint.setUser(staff); // Staff reporting
        complaint.setStaff(null);
        complaint.setIssueDescription(issueDescription + " for vehicle " + vehicleId);
        complaint.setStatus(ComplaintStatus.PENDING);
        Complaint savedComplaint = complaintRepository.save(complaint);
        logAudit(staff, "Reported issue for vehicle " + vehicleId);
        return savedComplaint;
    }

    @Override
    public Maintenance createMaintenance(Integer staffId, Integer vehicleId, String issue, LocalDateTime scheduledAt) {
        User staff = userRepository.findById(staffId).orElseThrow();
        Vehicle vehicle = vehicleRepository.findById(vehicleId).orElseThrow();
        if (!vehicle.getStation().getStationId().equals(staff.getStation().getStationId())) {
            throw new RuntimeException("Unauthorized station");
        }
        Maintenance m = new Maintenance();
        m.setVehicle(vehicle);
        m.setStation(staff.getStation());
        m.setStaff(staff);
        m.setIssueDescription(issue);
        m.setStatus(MaintenanceStatus.OPEN);
        m.setScheduledAt(scheduledAt);
        Maintenance saved = maintenanceRepository.save(m);
        logAudit(staff, "Created maintenance " + saved.getMaintenanceId());
        return saved;
    }

    @Override
    public Maintenance updateMaintenance(Integer staffId, Integer maintenanceId, String status, String remarks) {
        User staff = userRepository.findById(staffId).orElseThrow();
        Maintenance m = maintenanceRepository.findById(maintenanceId).orElseThrow();
        if (!m.getStation().getStationId().equals(staff.getStation().getStationId())) {
            throw new RuntimeException("Unauthorized station");
        }
        m.setStatus(MaintenanceStatus.fromString(status));
        m.setRemarks(remarks);
        if (MaintenanceStatus.CLOSED.equals(m.getStatus())) {
            m.setClosedAt(LocalDateTime.now());
        }
        Maintenance saved = maintenanceRepository.save(m);
        logAudit(staff, "Updated maintenance " + maintenanceId + " to " + status);
        return saved;
    }

    @Override
    public List<Maintenance> listMaintenance(Integer staffId, String status) {
        User staff = userRepository.findById(staffId).orElseThrow();
        if (status != null && !status.trim().isEmpty()) {
            return maintenanceRepository.findByStatus(MaintenanceStatus.fromString(status));
        }
        return maintenanceRepository.findByStationStationId(staff.getStation().getStationId());
    }

    // ============ PRIVATE HELPER METHODS ============

    private String saveFile(MultipartFile file) throws IOException {
        Path dirPath = Paths.get(uploadDir);
        Files.createDirectories(dirPath);
        String originalName = file.getOriginalFilename() != null
                ? Paths.get(file.getOriginalFilename()).getFileName().toString()
                : "photo.jpg";
        String uniqueName = java.util.UUID.randomUUID() + "_" + originalName;
        Path path = dirPath.resolve(uniqueName);
        Files.write(path, file.getBytes());
        return path.toString();
    }

    private void logAudit(User user, String action) {
        AuditLog log = new AuditLog();
        log.setUser(user);
        log.setAction(action);
        log.setTimestamp(LocalDateTime.now());
        auditLogRepository.save(log);
    }
}