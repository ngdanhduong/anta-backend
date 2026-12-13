export const money = (value?: number | string | null) => {
  if (value === null || value === undefined) return '—';
  return Number(value || 0).toLocaleString('vi-VN') + ' ₫';
};

export const formatDateTime = (value?: string | null) =>
  value ? new Date(value).toLocaleString('vi-VN') : '—';

export const formatDate = (value?: string | null) =>
  value ? new Date(value).toLocaleDateString('vi-VN') : '—';

export const formatTime = (value?: string | null) =>
  value
    ? new Date(value).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })
    : '—';

export const shortCode = (value?: string | null) =>
  value ? String(value).replace(/^ANTA-BK-/i, '').slice(0, 8).toUpperCase() : '—';

export const dateInput = (d: Date) => d.toISOString().slice(0, 10);

export const remainingTime = (deadline?: string | null) => {
  if (!deadline) return '0 phút';
  const ms = Date.parse(deadline) - Date.now();
  if (ms <= 0) return '0 phút';
  const h = Math.floor(ms / 3600000);
  const m = Math.floor((ms % 3600000) / 60000);
  return h > 0 ? `${h} giờ ${m} phút` : `${m} phút`;
};
