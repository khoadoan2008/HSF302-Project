import { useState, useEffect, useCallback } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { useAuth } from '@contexts/AuthContext';
import { bookingService } from '@services/booking.service';
import { staffService } from '@services/staff.service';
import StaffLayout from '@components/layout/StaffLayout/StaffLayout';
import LoadingSpinner from '@components/common/LoadingSpinner';
import ErrorMessage from '@components/common/ErrorMessage';
import SuccessMessage from '@components/common/SuccessMessage';

import './ContractDetailsPage.css';

const normalizeModelImage = (rawPath) => {
  if (!rawPath) return null;
  let normalized = rawPath.trim();
  if (!normalized) return null;
  if (/^data:image\//.test(normalized)) return normalized;
  normalized = normalized.replace(/\\/g, '/');
  if (normalized.startsWith('/public/')) normalized = normalized.replace('/public', '');
  else if (normalized.startsWith('public/')) normalized = normalized.replace('public', '');
  if (!normalized.startsWith('/')) normalized = `/${normalized}`;
  if (!/\.[a-z]{2,4}$/i.test(normalized)) normalized = `${normalized}.jpg`;
  return normalized;
};

const fallbackModelImage = (vehicle) => {
  const modelCode = vehicle?.model?.modelName || vehicle?.model?.vehicleType || vehicle?.model?.brand || '';
  const normalized = modelCode.toLowerCase().replace(/\s+/g, '');
  if (normalized.includes('urban') || normalized.includes('compact')) return '/images/models/urban-compact.svg';
  if (normalized.includes('executive') || normalized.includes('sedan')) return '/images/models/executive-sedan.svg';
  if (normalized.includes('adventure') || normalized.includes('suv')) return '/images/models/adventure-suv.svg';
  return '/images/models/default-vehicle.svg';
};

const getModelImage = (vehicle) => normalizeModelImage(vehicle?.model?.imageUrl) || fallbackModelImage(vehicle);

const formatDate = (dateString) => {
  if (!dateString) return '—';
  const date = new Date(dateString);
  return date.toLocaleDateString('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
};

const ContractDetailsPage = () => {
  const { id } = useParams();
  const navigate = useNavigate();
  const { user } = useAuth();
  const [booking, setBooking] = useState(null);
  const [contract, setContract] = useState(null);
  const [handoverReports, setHandoverReports] = useState([]);
  const [renterSignature, setRenterSignature] = useState('');
  const [staffSignature, setStaffSignature] = useState('');
  const [signing, setSigning] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [success, setSuccess] = useState(null);

  const fetchData = useCallback(async () => {
    try {
      const response = await bookingService.getContractByBookingId(id);
      if (response?.booking) {
        setBooking(response.booking);
        setRenterSignature((prev) => prev || response.booking.user?.name || '');
      }
      setContract(response?.contract || null);
      setHandoverReports(Array.isArray(response?.handoverReports) ? response.handoverReports : []);
      setStaffSignature((prev) => prev || user?.name || '');
    } catch (err) {
      setError(err.response?.data?.message || 'Không thể tải chi tiết hợp đồng.');
    } finally {
      setLoading(false);
    }
  }, [id, user?.name]);

  useEffect(() => {
    fetchData();
  }, [fetchData]);

  const handleSignContract = async (e) => {
    e.preventDefault();
    setError(null);
    setSuccess(null);
    setSigning(true);
    try {
      await staffService.signContract(user.userId, id, renterSignature, staffSignature);
      setSuccess('Đã ký và kích hoạt hợp đồng thuê xe thành công!');
      await fetchData();
    } catch (err) {
      setError(err.response?.data?.message || 'Không thể ký hợp đồng. Vui lòng thử lại.');
    } finally {
      setSigning(false);
    }
  };

  const goToCreateHandover = (reportType) => {
    if (!contract?.contractId) return;
    const vehicleId = booking?.vehicle?.vehicleId || '';
    navigate(
      `/staff/handover/create?contractId=${contract.contractId}&vehicleId=${vehicleId}&reportType=${reportType}`
    );
  };

  if (loading) {
    return (
      <StaffLayout>
        <div className="contract-details">
          <div className="contract-details__loading">
            <LoadingSpinner />
          </div>
        </div>
      </StaffLayout>
    );
  }

  if (!booking) {
    return (
      <StaffLayout>
        <div className="contract-details">
          <div className="contract-details__empty">
            <h2>Không tìm thấy hợp đồng</h2>
            <p>Hợp đồng bạn đang tìm kiếm không tồn tại hoặc đã bị xóa.</p>
            <button onClick={() => navigate('/staff/contracts')} className="btn btn-primary">
              Quay lại danh sách
            </button>
          </div>
        </div>
      </StaffLayout>
    );
  }

  const vehicleImage = getModelImage(booking.vehicle);

  return (
    <StaffLayout>
      <div className="contract-details">
        <div className="contract-details__header">
          <div>
            <span className="contract-details__eyebrow">Chi tiết hợp đồng</span>
            <h1>
              {contract?.contractId ? `Hợp đồng #${contract.contractId}` : `Booking #${booking.bookingId}`}
            </h1>
            <p>Thông tin chi tiết về hợp đồng và booking</p>
          </div>
        </div>

        <div className="contract-details__content">
          <div className="contract-details__main">
            <ErrorMessage message={error} onDismiss={() => setError(null)} />
            <SuccessMessage message={success} onDismiss={() => setSuccess(null)} />

            {/* Contract Information or Inline Sign Form */}
            {contract ? (
              <section className="contract-details__contract">
                <h2>Thông tin hợp đồng</h2>
                <div className="contract-details__contract-card">
                  <div className="contract-details__info-grid">
                    <div className="contract-details__info-item">
                      <span className="contract-details__info-label">Mã hợp đồng</span>
                      <strong className="contract-details__info-value">#{contract.contractId}</strong>
                    </div>
                    <div className="contract-details__info-item">
                      <span className="contract-details__info-label">Chữ ký khách hàng</span>
                      <strong className="contract-details__info-value">{contract.renterSignature || '—'}</strong>
                    </div>
                    <div className="contract-details__info-item">
                      <span className="contract-details__info-label">Chữ ký staff</span>
                      <strong className="contract-details__info-value">{contract.staffSignature || '—'}</strong>
                    </div>
                    <div className="contract-details__info-item">
                      <span className="contract-details__info-label">Ngày ký</span>
                      <strong className="contract-details__info-value">{formatDate(contract.signedAt)}</strong>
                    </div>
                    <div className="contract-details__info-item">
                      <span className="contract-details__info-label">Trạng thái hợp đồng</span>
                      <strong
                        className={`contract-details__badge ${
                          contract.status === 'ACTIVE' || contract.status === 'Active'
                            ? 'contract-details__badge--active'
                            : contract.status === 'COMPLETED' || contract.status === 'Completed'
                            ? 'contract-details__badge--completed'
                            : ''
                        }`}
                      >
                        {contract.status || '—'}
                      </strong>
                    </div>
                  </div>
                </div>
              </section>
            ) : (
              <section className="contract-details__contract">
                <h2>Ký &amp; Tạo hợp đồng thuê xe</h2>
                <div className="contract-details__contract-card">
                  <form onSubmit={handleSignContract}>
                    <div className="contract-details__info-grid">
                      <div className="contract-details__info-item">
                        <label htmlFor="renterSignature" className="contract-details__info-label">
                          Chữ ký khách hàng
                        </label>
                        <input
                          id="renterSignature"
                          type="text"
                          className="form-control mt-1"
                          value={renterSignature}
                          onChange={(e) => setRenterSignature(e.target.value)}
                          placeholder="Nhập họ tên / chữ ký khách hàng"
                          required
                        />
                      </div>
                      <div className="contract-details__info-item">
                        <label htmlFor="staffSignature" className="contract-details__info-label">
                          Chữ ký nhân viên bàn giao
                        </label>
                        <input
                          id="staffSignature"
                          type="text"
                          className="form-control mt-1"
                          value={staffSignature}
                          onChange={(e) => setStaffSignature(e.target.value)}
                          placeholder="Nhập họ tên / chữ ký nhân viên"
                          required
                        />
                      </div>
                    </div>
                    <div className="mt-3">
                      <button type="submit" className="btn btn-primary" disabled={signing}>
                        {signing ? <LoadingSpinner size="sm" /> : 'Ký & Kích hoạt hợp đồng'}
                      </button>
                    </div>
                  </form>
                </div>
              </section>
            )}

            {/* Handover Reports Section */}
            {contract && (
              <section className="contract-details__contract">
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '8px', marginBottom: '12px' }}>
                  <h2 style={{ margin: 0 }}>Biên bản bàn giao xe</h2>
                  <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
                    <button
                      type="button"
                      className="btn btn-sm btn-primary"
                      onClick={() => goToCreateHandover('PRE_RENTAL')}
                    >
                      + Lập biên bản giao xe (Pre-Rental)
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-outline-light"
                      onClick={() => goToCreateHandover('POST_RENTAL')}
                    >
                      + Lập biên bản nhận lại xe (Post-Rental)
                    </button>
                  </div>
                </div>
                <div className="contract-details__contract-card">
                  {handoverReports.length === 0 ? (
                    <p style={{ margin: 0, opacity: 0.8 }}>
                      Chưa có biên bản bàn giao nào cho hợp đồng này.
                    </p>
                  ) : (
                    <div className="table-responsive">
                      <table className="table table-sm mb-0" style={{ color: 'inherit' }}>
                        <thead>
                          <tr>
                            <th>Loại</th>
                            <th>Thời gian</th>
                            <th>Mức pin</th>
                            <th>Hiện trạng / Ghi chú</th>
                          </tr>
                        </thead>
                        <tbody>
                          {handoverReports.map((report) => (
                            <tr key={report.reportId}>
                              <td>
                                <strong>
                                  {report.reportType === 'PRE_RENTAL'
                                    ? 'Giao xe (Pre-Rental)'
                                    : 'Nhận lại xe (Post-Rental)'}
                                </strong>
                              </td>
                              <td>{formatDate(report.reportTime)}</td>
                              <td>{report.battery != null ? `${report.battery}%` : '—'}</td>
                              <td>{report.damageDescription || 'Không ghi nhận hư hỏng'}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>
              </section>
            )}

            {/* Booking Information */}
            <section className="contract-details__booking">
              <h2>Thông tin booking</h2>
              <div className="contract-details__booking-card">
                <div className="contract-details__info-grid">
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Mã booking</span>
                    <strong className="contract-details__info-value">#{booking.bookingId}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Trạng thái booking</span>
                    <strong className="contract-details__info-value">{booking.bookingStatus || '—'}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Thời gian nhận</span>
                    <strong className="contract-details__info-value">{formatDate(booking.startTime)}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Thời gian trả</span>
                    <strong className="contract-details__info-value">{formatDate(booking.endTime)}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Tổng chi phí</span>
                    <strong className="contract-details__info-value">
                      {booking.totalPrice ? `${booking.totalPrice.toLocaleString('vi-VN')} ₫` : '—'}
                    </strong>
                  </div>
                </div>
              </div>
            </section>

            {/* Vehicle Information */}
            <section className="contract-details__vehicle">
              <h2>Thông tin xe</h2>
              <div className="contract-details__vehicle-card">
                <div className="contract-details__vehicle-image">
                  <img src={vehicleImage} alt={booking.vehicle?.model?.modelName || 'EVR Vehicle'} />
                </div>
                <div className="contract-details__vehicle-info">
                  <div className="contract-details__vehicle-header">
                    <div>
                      <h3>{booking.vehicle?.model?.modelName || booking.vehicle?.model?.name || 'Mẫu xe EV'}</h3>
                      <p className="contract-details__vehicle-plate">Biển số: {booking.vehicle?.plateNumber || '—'}</p>
                    </div>
                    {booking.vehicle?.model?.brand && (
                      <span className="contract-details__vehicle-brand">{booking.vehicle.model.brand}</span>
                    )}
                  </div>
                  <div className="contract-details__vehicle-specs">
                    <div className="contract-details__spec-item">
                      <span className="contract-details__spec-label">Mức pin</span>
                      <strong className="contract-details__spec-value">{booking.vehicle?.batteryLevel ?? 0}%</strong>
                    </div>
                    <div className="contract-details__spec-item">
                      <span className="contract-details__spec-label">Trạng thái</span>
                      <strong className="contract-details__spec-value">{booking.vehicle?.status || '—'}</strong>
                    </div>
                    <div className="contract-details__spec-item">
                      <span className="contract-details__spec-label">Số km</span>
                      <strong className="contract-details__spec-value">
                        {booking.vehicle?.mileage ? `${booking.vehicle.mileage.toLocaleString('vi-VN')} km` : '—'}
                      </strong>
                    </div>
                  </div>
                </div>
              </div>
            </section>

            {/* Customer Information */}
            <section className="contract-details__customer">
              <h2>Thông tin khách hàng</h2>
              <div className="contract-details__customer-card">
                <div className="contract-details__info-grid">
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Tên khách hàng</span>
                    <strong className="contract-details__info-value">{booking.user?.name || '—'}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Email</span>
                    <strong className="contract-details__info-value">{booking.user?.email || '—'}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Số điện thoại</span>
                    <strong className="contract-details__info-value">{booking.user?.phone || '—'}</strong>
                  </div>
                </div>
              </div>
            </section>

            {/* Station Information */}
            <section className="contract-details__station">
              <h2>Thông tin trạm</h2>
              <div className="contract-details__station-card">
                <div className="contract-details__info-grid">
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Tên trạm</span>
                    <strong className="contract-details__info-value">{booking.station?.name || '—'}</strong>
                  </div>
                  <div className="contract-details__info-item">
                    <span className="contract-details__info-label">Địa chỉ</span>
                    <strong className="contract-details__info-value">{booking.station?.address || '—'}</strong>
                  </div>
                </div>
              </div>
            </section>
          </div>
        </div>

        <div className="contract-details__actions">
          <button onClick={() => navigate('/staff/contracts')} className="btn btn-outline-light">
            Quay lại danh sách
          </button>
        </div>
      </div>
    </StaffLayout>
  );
};

export default ContractDetailsPage;

