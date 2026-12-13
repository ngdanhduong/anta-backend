import React from 'react';

const STATUS_MAP: Record<string, { label: string; tone: 'ok' | 'warn' | 'bad' | 'info' | 'neutral' }> = {
  ACTIVE: { label: 'Hoạt động', tone: 'ok' },
  CONFIRMED: { label: 'Đã xác nhận', tone: 'ok' },
  SUCCEEDED: { label: 'Thành công', tone: 'ok' },
  APPROVED: { label: 'Đã duyệt', tone: 'ok' },
  PLAYING: { label: 'Đang chơi', tone: 'info' },
  COMPLETED: { label: 'Hoàn thành', tone: 'info' },
  PENDING_PAYMENT: { label: 'Chờ thanh toán', tone: 'warn' },
  PENDING_OWNER_CONFIRMATION: { label: 'Chờ chủ sân duyệt', tone: 'warn' },
  CREATED: { label: 'Đang chờ', tone: 'warn' },
  NEEDS_REVIEW: { label: 'Tiền đến muộn', tone: 'warn' },
  MANUAL_REVIEW: { label: 'Cần chuyển tay', tone: 'warn' },
  PENDING: { label: 'Chờ duyệt', tone: 'warn' },
  REJECTED: { label: 'Từ chối', tone: 'bad' },
  FAILED: { label: 'Thất bại', tone: 'bad' },
  CANCELLED: { label: 'Đã hủy', tone: 'bad' },
  DELETED: { label: 'Đã xóa', tone: 'bad' },
  DISABLED: { label: 'Vô hiệu hóa', tone: 'bad' },
  EXPIRED: { label: 'Hết hạn', tone: 'neutral' },
};

const TONE_CLASSES = {
  ok: 'bg-emerald-50 text-emerald-700 ring-emerald-600/20 dark:bg-emerald-500/10 dark:text-emerald-300 dark:ring-emerald-400/25',
  warn: 'bg-amber-50 text-amber-700 ring-amber-600/20 dark:bg-amber-500/10 dark:text-amber-300 dark:ring-amber-400/25',
  bad: 'bg-rose-50 text-rose-700 ring-rose-600/20 dark:bg-rose-500/10 dark:text-rose-300 dark:ring-rose-400/25',
  info: 'bg-sky-50 text-sky-700 ring-sky-600/20 dark:bg-sky-500/10 dark:text-sky-300 dark:ring-sky-400/25',
  neutral: 'bg-slate-100 text-slate-600 ring-slate-500/20 dark:bg-slate-800 dark:text-slate-300 dark:ring-slate-600/30',
};

const DOT_CLASSES = {
  ok: 'bg-emerald-500 dark:bg-emerald-400',
  warn: 'bg-amber-500 dark:bg-amber-400',
  bad: 'bg-rose-500 dark:bg-rose-400',
  info: 'bg-sky-500 dark:bg-sky-400',
  neutral: 'bg-slate-400 dark:bg-slate-500',
};

export function StatusBadge({
  status,
  startsAt,
  endsAt,
}: {
  status?: string;
  startsAt?: string;
  endsAt?: string;
}) {
  let resolved = status || '—';
  if (resolved === 'CONFIRMED' && startsAt && endsAt) {
    const now = Date.now();
    const s = Date.parse(startsAt);
    const e = Date.parse(endsAt);
    if (now >= s && now < e) resolved = 'PLAYING';
    else if (now >= e) resolved = 'COMPLETED';
  }
  const meta = STATUS_MAP[resolved] || { label: resolved, tone: 'warn' as const };
  return (
    <span
      className={`inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[11px] font-semibold ring-1 ring-inset whitespace-nowrap select-none ${TONE_CLASSES[meta.tone]}`}
    >
      <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${DOT_CLASSES[meta.tone]}`} aria-hidden="true" />
      {meta.label}
    </span>
  );
}
