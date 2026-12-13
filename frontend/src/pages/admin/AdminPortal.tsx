import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  LayoutDashboard,
  ClipboardCheck,
  Users,
  CalendarDays,
  CreditCard,
  RotateCcw,
  UserX,
  FileText,
  RefreshCw,
  LogOut,
  Menu,
  X,
  Search,
  Check,
  Ban,
  ShieldCheck,
  ArrowUpRight,
  Clock,
  MapPin,
} from 'lucide-react';
import {
  ResponsiveContainer,
  BarChart,
  Bar,
  XAxis,
  YAxis,
  Tooltip,
  CartesianGrid,
  Cell,
} from 'recharts';
import { createScopedClient, tokenStore } from '../../lib/api';
import { formatDateTime, money, shortCode } from '../../lib/format';
import { LoginView } from '../../components/LoginView';
import { StatusBadge } from '../../components/StatusBadge';
import { Modal } from '../../components/Modal';
import { ThemeToggle } from '../../components/ThemeToggle';
import { ToastContainer, ToastMessage } from '../../components/Toast';

type AdminTab =
  | 'overview'
  | 'submissions'
  | 'users'
  | 'bookings'
  | 'payments'
  | 'refunds'
  | 'deletions'
  | 'audit';

const TABS: { id: AdminTab; label: string; sub: string; icon: any }[] = [
  { id: 'overview', label: 'Tổng quan', sub: 'Số liệu vận hành, doanh thu & cảnh báo toàn hệ thống', icon: LayoutDashboard },
  { id: 'submissions', label: 'Duyệt cơ sở', sub: 'Kiểm duyệt hồ sơ đăng ký cơ sở mới và thêm sân con', icon: ClipboardCheck },
  { id: 'users', label: 'Người dùng', sub: 'Tìm kiếm tài khoản và phân quyền quản lý chi nhánh', icon: Users },
  { id: 'bookings', label: 'Đặt sân', sub: 'Giám sát toàn bộ đơn đặt sân trên hệ thống', icon: CalendarDays },
  { id: 'payments', label: 'Thanh toán', sub: 'Theo dõi giao dịch & xử lý tiền đến muộn', icon: CreditCard },
  { id: 'refunds', label: 'Hoàn tiền', sub: 'Xử lý yêu cầu hoàn tiền thủ công & đối soát mã GD', icon: RotateCcw },
  { id: 'deletions', label: 'Xóa tài khoản', sub: 'Theo dõi yêu cầu ẩn danh và xóa dữ liệu cá nhân', icon: UserX },
  { id: 'audit', label: 'Nhật ký', sub: 'Lịch sử thao tác hệ thống và phân quyền gần nhất', icon: FileText },
];

export function AdminPortal() {
  const [authed, setAuthed] = useState<boolean>(() => Boolean(tokenStore.get('admin', 'access')));
  const [me, setMe] = useState<any>(null);
  const [branches, setBranches] = useState<any[]>([]);
  const [tab, setTab] = useState<AdminTab>('overview');
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [toasts, setToasts] = useState<ToastMessage[]>([]);

  // Tab states
  const [stats, setStats] = useState<any>(null);
  const [submissions, setSubmissions] = useState<any[]>([]);
  const [subFilter, setSubFilter] = useState('');
  const [users, setUsers] = useState<any[]>([]);
  const [userQuery, setUserQuery] = useState('');
  const [bookings, setBookings] = useState<any[]>([]);
  const [bookingFilter, setBookingFilter] = useState('');
  const [payments, setPayments] = useState<any[]>([]);
  const [paymentFilter, setPaymentFilter] = useState('');
  const [refunds, setRefunds] = useState<any[]>([]);
  const [refundFilter, setRefundFilter] = useState('');
  const [deletions, setDeletions] = useState<any[]>([]);
  const [audits, setAudits] = useState<any[]>([]);

  // Modal state
  const [activeModal, setActiveModal] = useState<any>(null);
  const [modalInput, setModalInput] = useState('');
  const [modalBusy, setModalBusy] = useState(false);

  const pushToast = useCallback((text: string, type: 'success' | 'error' = 'success') => {
    const id = Date.now() + Math.random();
    setToasts((prev) => [...prev, { id, text, type }]);
    setTimeout(() => setToasts((prev) => prev.filter((t) => t.id !== id)), 4000);
  }, []);

  const api = useMemo(
    () =>
      createScopedClient('admin', () => {
        setAuthed(false);
        setMe(null);
      }),
    []
  );

  const loadBootstrap = useCallback(async () => {
    try {
      const [profile, branchList, overviewStats] = await Promise.all([
        api.get('/users/me'),
        api.get('/admin/branches'),
        api.get('/admin/stats').catch(() => null),
      ]);
      setMe(profile);
      setBranches(Array.isArray(branchList) ? branchList : []);
      if (overviewStats) setStats(overviewStats);
      setAuthed(true);
    } catch (err: any) {
      tokenStore.clear('admin');
      setAuthed(false);
      throw err;
    }
  }, [api]);

  const loadTabData = useCallback(async () => {
    if (!authed) return;
    setLoading(true);
    try {
      if (tab === 'overview') {
        const s = await api.get('/admin/stats');
        setStats(s);
      } else if (tab === 'submissions') {
        const rows = await api.get('/admin/submissions', { params: subFilter ? { status: subFilter } : {} });
        setSubmissions(Array.isArray(rows) ? rows : []);
      } else if (tab === 'users') {
        const rows = await api.get('/admin/users', { params: userQuery ? { q: userQuery } : {} });
        setUsers(Array.isArray(rows) ? rows : []);
      } else if (tab === 'bookings') {
        const rows = await api.get('/admin/bookings', { params: bookingFilter ? { status: bookingFilter } : {} });
        setBookings(Array.isArray(rows) ? rows : []);
      } else if (tab === 'payments') {
        const rows = await api.get('/admin/payment-intents', { params: paymentFilter ? { status: paymentFilter } : {} });
        setPayments(Array.isArray(rows) ? rows : []);
      } else if (tab === 'refunds') {
        const rows = await api.get('/admin/refunds', { params: refundFilter ? { status: refundFilter } : {} });
        setRefunds(Array.isArray(rows) ? rows : []);
      } else if (tab === 'deletions') {
        const rows = await api.get('/admin/deletion-requests');
        setDeletions(Array.isArray(rows) ? rows : []);
      } else if (tab === 'audit') {
        const rows = await api.get('/admin/audit-events');
        setAudits(Array.isArray(rows) ? rows : []);
      }
    } catch (err: any) {
      pushToast(err.message, 'error');
    } finally {
      setLoading(false);
    }
  }, [authed, tab, subFilter, userQuery, bookingFilter, paymentFilter, refundFilter, api, pushToast]);

  useEffect(() => {
    if (tokenStore.get('admin', 'access')) {
      loadBootstrap().catch(() => {});
    }
  }, [loadBootstrap]);

  useEffect(() => {
    if (authed) {
      loadTabData();
    }
  }, [authed, loadTabData]);

  const handleLogin = async (identifier: string, password: string) => {
    const tokens: any = await api.post('/public/auth/login', {
      identifier,
      password,
      deviceId: 'admin-portal',
    });
    tokenStore.set('admin', 'access', tokens.accessToken);
    tokenStore.set('admin', 'refresh', tokens.refreshToken);
    await loadBootstrap();
  };

  const handleLogout = async () => {
    try {
      await api.post('/auth/logout');
    } catch {
      // ignore
    }
    tokenStore.clear('admin');
    setAuthed(false);
    setMe(null);
  };

  if (!authed) {
    return <LoginView roleType="admin" onLogin={handleLogin} />;
  }

  const currentTabMeta = TABS.find((t) => t.id === tab) || TABS[0];
  const pendingSubsCount = stats?.pendingBranchSubmissions || 0;

  return (
    <div className="min-h-screen flex bg-slate-50 dark:bg-slate-950 text-slate-900 dark:text-slate-100">
      {/* Mobile Backdrop */}
      {sidebarOpen && (
        <div
          className="fixed inset-0 z-30 bg-slate-950/50 backdrop-blur-xs lg:hidden"
          onClick={() => setSidebarOpen(false)}
        />
      )}

      {/* Sidebar */}
      <aside
        className={`fixed lg:sticky top-0 left-0 z-40 h-screen w-72 shrink-0 bg-white dark:bg-slate-900 border-r border-slate-200/90 dark:border-slate-800 flex flex-col transition-transform duration-200 ${
          sidebarOpen ? 'translate-x-0' : '-translate-x-full lg:translate-x-0'
        }`}
      >
        <div className="h-16 px-5 border-b border-slate-100 dark:border-slate-800 flex items-center justify-between">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-xl bg-gradient-to-br from-brand-500 to-emerald-500 flex items-center justify-center text-white shadow-sm shadow-brand-500/25">
              <ShieldCheck className="w-4 h-4" />
            </div>
            <div>
              <div className="font-extrabold text-sm leading-tight text-slate-900 dark:text-white">
                Anta Admin
              </div>
              <div className="text-[11px] font-medium text-slate-400">Quản trị toàn sàn</div>
            </div>
          </div>
          <button
            type="button"
            onClick={() => setSidebarOpen(false)}
            aria-label="Đóng thanh điều hướng"
            className="lg:hidden p-1.5 rounded-lg text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <nav className="flex-1 overflow-y-auto p-3.5 space-y-1">
          {TABS.map((item) => {
            const Icon = item.icon;
            const active = tab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setTab(item.id);
                  setSidebarOpen(false);
                }}
                className={`w-full flex items-center justify-between px-3.5 py-2.5 rounded-xl text-sm font-medium transition-colors ${
                  active
                    ? 'bg-brand-50 text-brand-700 ring-1 ring-inset ring-brand-600/15 dark:bg-brand-950/80 dark:text-brand-300 dark:ring-brand-500/25 font-semibold'
                    : 'text-slate-600 dark:text-slate-400 hover:bg-slate-100/80 dark:hover:bg-slate-800/60 hover:text-slate-900 dark:hover:text-white'
                }`}
              >
                <span className="flex items-center gap-3">
                  <Icon
                    className={`w-4 h-4 shrink-0 ${
                      active ? 'text-brand-600 dark:text-brand-400' : 'text-slate-400'
                    }`}
                  />
                  {item.label}
                </span>
                {item.id === 'submissions' && pendingSubsCount > 0 && (
                  <span className="px-2 py-0.5 rounded-full text-[11px] font-bold bg-amber-500 text-white tabular-nums">
                    {pendingSubsCount}
                  </span>
                )}
              </button>
            );
          })}
        </nav>

        <div className="p-4 border-t border-slate-100 dark:border-slate-800 space-y-3 bg-slate-50/40 dark:bg-slate-950/20">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-full bg-brand-100 dark:bg-brand-900/80 text-brand-700 dark:text-brand-200 font-bold text-sm flex items-center justify-center shrink-0 ring-1 ring-inset ring-brand-500/20">
              {(me?.displayName || me?.identifier || 'A').charAt(0).toUpperCase()}
            </div>
            <div className="min-w-0 flex-1">
              <div className="text-xs font-bold text-slate-900 dark:text-white truncate">
                {me?.displayName || 'System Admin'}
              </div>
              <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate">
                {me?.identifier}
              </div>
            </div>
          </div>
          <button
            type="button"
            onClick={handleLogout}
            className="w-full flex items-center justify-center gap-2 px-3 py-2 rounded-xl text-xs font-semibold text-rose-600 dark:text-rose-400 bg-rose-50/80 dark:bg-rose-950/40 hover:bg-rose-100 dark:hover:bg-rose-950/70 transition-colors"
          >
            <LogOut className="w-3.5 h-3.5" /> Đăng xuất
          </button>
        </div>
      </aside>

      {/* Main Content */}
      <div className="flex-1 min-w-0 flex flex-col">
        <header className="sticky top-0 z-20 h-16 px-4 lg:px-8 bg-white/85 dark:bg-slate-950/85 backdrop-blur-md border-b border-slate-200/80 dark:border-slate-800 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={() => setSidebarOpen(true)}
              aria-label="Mở thanh điều hướng"
              className="lg:hidden p-2 rounded-xl border border-slate-200 dark:border-slate-800 text-slate-600 dark:text-slate-300"
            >
              <Menu className="w-4 h-4" />
            </button>
            <div className="min-w-0">
              <h1 className="text-base lg:text-lg font-extrabold text-slate-900 dark:text-white truncate">
                {currentTabMeta.label}
              </h1>
              <p className="hidden sm:block text-xs text-slate-500 truncate">{currentTabMeta.sub}</p>
            </div>
          </div>

          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={loadTabData}
              disabled={loading}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-semibold border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 hover:bg-slate-50 dark:hover:bg-slate-800 shadow-2xs transition-colors"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
              <span className="hidden sm:inline">Làm mới</span>
            </button>
            <ThemeToggle />
          </div>
        </header>

        <main className="flex-1 p-4 lg:p-8 max-w-7xl w-full mx-auto space-y-6">
          {/* OVERVIEW */}
          {tab === 'overview' && stats && (
            <>
              <div className="grid sm:grid-cols-2 lg:grid-cols-4 gap-4">
                {[
                  {
                    label: 'Tổng tiền đã thu',
                    value: money(stats.payments?.paid),
                    sub: `${stats.payments?.count || 0} giao dịch thành công`,
                    accent: 'text-emerald-600 dark:text-emerald-400',
                    onClick: () => setTab('payments'),
                  },
                  {
                    label: 'Hồ sơ sân chờ duyệt',
                    value: stats.pendingBranchSubmissions || 0,
                    sub: 'Đăng ký cơ sở / sân mới',
                    accent:
                      (stats.pendingBranchSubmissions || 0) > 0
                        ? 'text-amber-600 dark:text-amber-400'
                        : 'text-slate-900 dark:text-white',
                    onClick: () => {
                      setSubFilter('PENDING');
                      setTab('submissions');
                    },
                  },
                  {
                    label: 'Đặt sân đã xác nhận',
                    value: stats.bookings?.confirmed || 0,
                    sub: `${stats.bookings?.pending || 0} đơn đang chờ`,
                    accent: 'text-sky-600 dark:text-sky-400',
                    onClick: () => setTab('bookings'),
                  },
                  {
                    label: 'Người dùng hoạt động',
                    value: `${stats.users?.active || 0} / ${stats.users?.total || 0}`,
                    sub: 'Tài khoản ACTIVE toàn sàn',
                    accent: 'text-slate-900 dark:text-white',
                    onClick: () => setTab('users'),
                  },
                ].map((kpi) => (
                  <button
                    key={kpi.label}
                    type="button"
                    onClick={kpi.onClick}
                    className="text-left p-5 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 hover:border-brand-500/60 shadow-card hover:shadow-card-hover transition-all group"
                  >
                    <div className="flex items-center justify-between text-xs font-semibold text-slate-500 dark:text-slate-400">
                      <span>{kpi.label}</span>
                      <ArrowUpRight className="w-4 h-4 opacity-40 group-hover:opacity-100 group-hover:text-brand-600 transition-opacity" />
                    </div>
                    <div className={`mt-2 text-2xl font-extrabold tabular-nums ${kpi.accent}`}>
                      {kpi.value}
                    </div>
                    <div className="mt-1 text-xs text-slate-400 tabular-nums">{kpi.sub}</div>
                  </button>
                ))}
              </div>

              <div className="grid lg:grid-cols-3 gap-6">
                {/* Bar Chart */}
                <div className="lg:col-span-2 p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card">
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-1">
                    Phân bổ trạng thái đơn đặt sân
                  </h3>
                  <p className="text-xs text-slate-500 mb-5">
                    Tổng hợp thời gian thực từ BOOKING-SERVICE
                  </p>
                  <div className="h-64">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart
                        data={[
                          { name: 'Đã xác nhận', count: stats.bookings?.confirmed || 0 },
                          { name: 'Đang chờ', count: stats.bookings?.pending || 0 },
                          { name: 'Đã hủy', count: stats.bookings?.cancelled || 0 },
                          { name: 'GD thành công', count: stats.payments?.count || 0 },
                        ]}
                      >
                        <CartesianGrid strokeDasharray="3 3" stroke="#94a3b8" opacity={0.2} />
                        <XAxis dataKey="name" tick={{ fontSize: 12 }} />
                        <YAxis allowDecimals={false} tick={{ fontSize: 12 }} />
                        <Tooltip
                          contentStyle={{
                            borderRadius: '12px',
                            border: '1px solid #e2e8f0',
                            fontSize: '12px',
                          }}
                        />
                        <Bar dataKey="count" radius={[8, 8, 0, 0]} maxBarSize={56}>
                          {['#10b981', '#f59e0b', '#f43f5e', '#0284c7'].map((c, idx) => (
                            <Cell key={idx} fill={c} />
                          ))}
                        </Bar>
                      </BarChart>
                    </ResponsiveContainer>
                  </div>
                </div>

                {/* Actionable Alerts */}
                <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-3">
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                    Cảnh báo cần xử lý
                  </h3>
                  <p className="text-xs text-slate-500">Các đầu việc cần Admin kiểm tra thủ công</p>
                  <div className="space-y-2.5 pt-2">
                    {[
                      {
                        title: 'Hồ sơ đăng ký sân chờ duyệt',
                        count: stats.pendingBranchSubmissions || 0,
                        action: () => {
                          setSubFilter('PENDING');
                          setTab('submissions');
                        },
                      },
                      {
                        title: 'Yêu cầu hoàn tiền đang mở',
                        count: stats.openRefunds || 0,
                        action: () => setTab('refunds'),
                      },
                      {
                        title: 'Tiền đến muộn cần đối soát',
                        count: stats.latePaymentsToReview || 0,
                        action: () => {
                          setPaymentFilter('NEEDS_REVIEW');
                          setTab('payments');
                        },
                      },
                      {
                        title: 'Yêu cầu xóa tài khoản',
                        count: stats.pendingDeletions || 0,
                        action: () => setTab('deletions'),
                      },
                    ].map((al) => (
                      <button
                        key={al.title}
                        type="button"
                        onClick={al.action}
                        className="w-full flex items-center justify-between p-3.5 rounded-xl bg-slate-50 dark:bg-slate-950 hover:bg-slate-100 dark:hover:bg-slate-800/80 border border-slate-200/80 dark:border-slate-800 transition-colors text-left"
                      >
                        <span className="text-xs font-medium text-slate-700 dark:text-slate-200">
                          {al.title}
                        </span>
                        <span
                          className={`px-2.5 py-0.5 rounded-full text-xs font-bold tabular-nums ${
                            al.count > 0
                              ? 'bg-amber-100 text-amber-800 dark:bg-amber-950 dark:text-amber-300'
                              : 'bg-slate-200/70 text-slate-600 dark:bg-slate-800 dark:text-slate-400'
                          }`}
                        >
                          {al.count}
                        </span>
                      </button>
                    ))}
                  </div>
                  <div className="pt-3 border-t border-slate-100 dark:border-slate-800 text-xs flex justify-between text-slate-500 tabular-nums">
                    <span>Tổng đã hoàn trả:</span>
                    <strong className="text-slate-800 dark:text-slate-200">
                      {money(stats.payments?.refunded)}
                    </strong>
                  </div>
                </div>
              </div>
            </>
          )}

          {/* SUBMISSIONS */}
          {tab === 'submissions' && (
            <div className="space-y-4">
              <div className="flex flex-wrap items-center gap-2">
                {[
                  ['', 'Tất cả'],
                  ['PENDING', 'Chờ duyệt'],
                  ['APPROVED', 'Đã duyệt'],
                  ['REJECTED', 'Đã từ chối'],
                ].map(([val, label]) => (
                  <button
                    key={val}
                    type="button"
                    onClick={() => setSubFilter(val)}
                    className={`px-3.5 py-2 rounded-xl text-xs font-semibold border transition-colors ${
                      subFilter === val
                        ? 'bg-brand-600 text-white border-brand-600 shadow-2xs'
                        : 'bg-white dark:bg-slate-900 border-slate-200 dark:border-slate-800 text-slate-600 dark:text-slate-300 hover:border-brand-500'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              {submissions.length === 0 ? (
                <div className="p-10 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card text-center text-sm text-slate-500">
                  Không có hồ sơ đăng ký sân nào phù hợp.
                </div>
              ) : (
                <div className="space-y-4">
                  {submissions.map((sub) => (
                    <div
                      key={sub.id}
                      className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-4"
                    >
                      <div className="flex flex-wrap items-start justify-between gap-4">
                        <div>
                          <div className="flex items-center gap-2.5 flex-wrap">
                            <h3 className="text-base font-bold text-slate-900 dark:text-white">
                              {sub.name}
                            </h3>
                            <StatusBadge status={sub.status} />
                          </div>
                          <div className="mt-1.5 text-xs text-slate-500 flex flex-wrap gap-x-4 gap-y-1 tabular-nums">
                            <span>
                              {sub.submission_type === 'ADD_YARDS'
                                ? `Thêm sân vào: ${sub.target_branch_name || sub.name}`
                                : 'Đăng ký cơ sở mới'}
                            </span>
                            <span>
                              Chủ hồ sơ: {sub.owner_name} ({sub.owner_identifier})
                            </span>
                            <span>Gửi lúc {formatDateTime(sub.created_at)}</span>
                          </div>
                        </div>

                        {sub.status === 'PENDING' && (
                          <div className="flex items-center gap-2">
                            <button
                              type="button"
                              onClick={() => {
                                setModalInput('Hồ sơ đạt yêu cầu, đã kích hoạt lên hệ thống Anta.');
                                setActiveModal({ type: 'approve-sub', sub });
                              }}
                              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-semibold bg-emerald-600 hover:bg-emerald-700 text-white shadow-2xs transition-colors"
                            >
                              <Check className="w-3.5 h-3.5" /> Duyệt &amp; lên sàn
                            </button>
                            <button
                              type="button"
                              onClick={() => {
                                setModalInput('');
                                setActiveModal({ type: 'reject-sub', sub });
                              }}
                              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-semibold bg-rose-50 hover:bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300 border border-rose-200 dark:border-rose-800 transition-colors"
                            >
                              <Ban className="w-3.5 h-3.5" /> Từ chối
                            </button>
                          </div>
                        )}
                      </div>

                      <div className="grid md:grid-cols-3 gap-4 pt-3.5 border-t border-slate-100 dark:border-slate-800 text-xs">
                        <div className="md:col-span-2 space-y-2.5">
                          <div className="flex items-center gap-1.5 text-slate-600 dark:text-slate-400 tabular-nums">
                            <MapPin className="w-3.5 h-3.5 text-brand-500 shrink-0" />
                            <span>
                              {sub.address} · {String(sub.opening_hour).padStart(2, '0')}:00–
                              {String(sub.closing_hour).padStart(2, '0')}:00
                            </span>
                          </div>
                          {sub.description && (
                            <div>
                              <span className="font-semibold text-slate-700 dark:text-slate-300">
                                Mô tả:{' '}
                              </span>
                              <span className="text-slate-500">{sub.description}</span>
                            </div>
                          )}
                          <div>
                            <div className="font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
                              Danh sách sân con ({sub.yards?.length || 0})
                            </div>
                            <div className="flex flex-wrap gap-2 tabular-nums">
                              {(sub.yards || []).map((y: any, i: number) => (
                                <span
                                  key={i}
                                  className="px-2.5 py-1 rounded-lg bg-slate-100 dark:bg-slate-800 font-medium text-slate-700 dark:text-slate-200"
                                >
                                  {y.name} · {y.sport_name} · {money(y.hourly_price)}/h
                                </span>
                              ))}
                            </div>
                          </div>
                          {sub.review_note && (
                            <div className="p-2.5 rounded-xl bg-slate-50 dark:bg-slate-950 border border-slate-200/70 dark:border-slate-800 text-slate-500">
                              Ghi chú duyệt: {sub.review_note}
                            </div>
                          )}
                        </div>

                        <div>
                          <div className="font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
                            Hình ảnh ({sub.images?.length || 0})
                          </div>
                          {sub.images?.length > 0 ? (
                            <div className="grid grid-cols-3 gap-2">
                              {sub.images.map((u: string, i: number) => (
                                <img
                                  key={i}
                                  src={u}
                                  alt={sub.name}
                                  className="w-full h-16 object-cover rounded-lg border border-slate-200 dark:border-slate-700"
                                />
                              ))}
                            </div>
                          ) : (
                            <span className="text-slate-400">Chưa đính kèm ảnh</span>
                          )}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {/* USERS */}
          {tab === 'users' && (
            <div className="space-y-4">
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  loadTabData();
                }}
                className="flex flex-wrap items-center gap-2.5"
              >
                <div className="relative flex-1 min-w-[240px] max-w-md">
                  <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
                  <input
                    value={userQuery}
                    onChange={(e) => setUserQuery(e.target.value)}
                    placeholder="Tìm email, SĐT, tên hiển thị hoặc ID..."
                    className="w-full pl-10 pr-4 py-2 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 text-sm focus:outline-none focus:ring-2 focus:ring-brand-500"
                  />
                </div>
                <button
                  type="submit"
                  className="px-4 py-2 rounded-xl bg-brand-600 hover:bg-brand-700 text-white text-xs font-semibold shadow-2xs transition-colors"
                >
                  Tìm kiếm
                </button>
              </form>

              <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
                <table className="w-full text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                      <th className="py-3.5 px-4">Tài khoản</th>
                      <th className="py-3.5 px-4">Tên hiển thị</th>
                      <th className="py-3.5 px-4">Trạng thái</th>
                      <th className="py-3.5 px-4">Quyền hiện tại</th>
                      <th className="py-3.5 px-4">Cấp quyền mới</th>
                      <th className="py-3.5 px-4">Tạo lúc</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                    {users.length === 0 ? (
                      <tr>
                        <td colSpan={6} className="py-10 text-center text-slate-400">
                          Không tìm thấy tài khoản nào.
                        </td>
                      </tr>
                    ) : (
                      users.map((u) => (
                        <UserRow
                          key={u.id}
                          user={u}
                          branches={branches}
                          onGrant={async (role, branchId) => {
                            try {
                              await api.post('/admin/roles', {
                                userId: u.id,
                                role,
                                ...(branchId ? { branchId } : {}),
                              });
                              pushToast('Đã cấp quyền thành công.');
                              loadTabData();
                            } catch (err: any) {
                              pushToast(err.message, 'error');
                            }
                          }}
                          onRevoke={(roleObj) =>
                            setActiveModal({ type: 'revoke-role', user: u, roleObj })
                          }
                        />
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* BOOKINGS */}
          {tab === 'bookings' && (
            <div className="space-y-4">
              <div className="flex flex-wrap gap-2">
                {[
                  ['', 'Tất cả'],
                  ['PENDING_PAYMENT', 'Chờ thanh toán'],
                  ['PENDING_OWNER_CONFIRMATION', 'Chờ chủ sân duyệt'],
                  ['CONFIRMED', 'Đã xác nhận'],
                  ['CANCELLED', 'Đã hủy'],
                  ['EXPIRED', 'Hết hạn'],
                ].map(([val, label]) => (
                  <button
                    key={val}
                    type="button"
                    onClick={() => setBookingFilter(val)}
                    className={`px-3.5 py-2 rounded-xl text-xs font-semibold border transition-colors ${
                      bookingFilter === val
                        ? 'bg-brand-600 text-white border-brand-600 shadow-2xs'
                        : 'bg-white dark:bg-slate-900 border-slate-200 dark:border-slate-800 text-slate-600 dark:text-slate-300 hover:border-brand-500'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
                <table className="w-full text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                      <th className="py-3.5 px-4">Mã đơn</th>
                      <th className="py-3.5 px-4">Khách</th>
                      <th className="py-3.5 px-4">Chi nhánh / Sân</th>
                      <th className="py-3.5 px-4">Thời gian chơi</th>
                      <th className="py-3.5 px-4">Số tiền</th>
                      <th className="py-3.5 px-4">Trạng thái</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                    {bookings.length === 0 ? (
                      <tr>
                        <td colSpan={6} className="py-10 text-center text-slate-400">
                          Không có đơn đặt sân nào.
                        </td>
                      </tr>
                    ) : (
                      bookings.map((b) => (
                        <tr
                          key={b.id}
                          className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40 transition-colors"
                        >
                          <td className="py-3.5 px-4 font-mono font-bold tabular-nums">
                            {shortCode(b.id)}
                          </td>
                          <td className="py-3.5 px-4">{b.identifier}</td>
                          <td className="py-3.5 px-4">
                            <div className="font-semibold text-slate-900 dark:text-white">
                              {b.branch}
                            </div>
                            <div className="text-slate-400">{b.yard}</div>
                          </td>
                          <td className="py-3.5 px-4 tabular-nums">
                            <div>{formatDateTime(b.starts_at)}</div>
                            <div className="text-slate-400">đến {formatDateTime(b.ends_at)}</div>
                          </td>
                          <td className="py-3.5 px-4 font-bold tabular-nums">{money(b.amount)}</td>
                          <td className="py-3.5 px-4">
                            <StatusBadge status={b.status} />
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* PAYMENTS */}
          {tab === 'payments' && (
            <div className="space-y-4">
              <div className="flex flex-wrap gap-2">
                {[
                  ['', 'Tất cả'],
                  ['NEEDS_REVIEW', 'Tiền đến muộn'],
                  ['SUCCEEDED', 'Thành công'],
                  ['CREATED', 'Đang chờ'],
                  ['EXPIRED', 'Hết hạn'],
                ].map(([val, label]) => (
                  <button
                    key={val}
                    type="button"
                    onClick={() => setPaymentFilter(val)}
                    className={`px-3.5 py-2 rounded-xl text-xs font-semibold border transition-colors ${
                      paymentFilter === val
                        ? 'bg-brand-600 text-white border-brand-600 shadow-2xs'
                        : 'bg-white dark:bg-slate-900 border-slate-200 dark:border-slate-800 text-slate-600 dark:text-slate-300 hover:border-brand-500'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
                <table className="w-full text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                      <th className="py-3.5 px-4">Mã đơn</th>
                      <th className="py-3.5 px-4">Khách</th>
                      <th className="py-3.5 px-4">Cổng / Loại</th>
                      <th className="py-3.5 px-4">Số tiền</th>
                      <th className="py-3.5 px-4">Trạng thái</th>
                      <th className="py-3.5 px-4">Hoàn tiền</th>
                      <th className="py-3.5 px-4">Cập nhật</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                    {payments.length === 0 ? (
                      <tr>
                        <td colSpan={7} className="py-10 text-center text-slate-400">
                          Không có giao dịch nào.
                        </td>
                      </tr>
                    ) : (
                      payments.map((p) => (
                        <tr
                          key={p.id}
                          className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40 transition-colors"
                        >
                          <td className="py-3.5 px-4 font-mono font-bold tabular-nums">
                            {p.order_code || shortCode(p.id)}
                          </td>
                          <td className="py-3.5 px-4">{p.identifier}</td>
                          <td className="py-3.5 px-4">
                            {p.provider} · <span className="text-slate-400">{p.target}</span>
                          </td>
                          <td className="py-3.5 px-4 font-bold tabular-nums">{money(p.amount)}</td>
                          <td className="py-3.5 px-4">
                            <StatusBadge status={p.status} />
                          </td>
                          <td className="py-3.5 px-4">
                            {p.refund_status ? (
                              <StatusBadge status={p.refund_status} />
                            ) : p.status === 'NEEDS_REVIEW' ? (
                              <button
                                type="button"
                                onClick={() => setActiveModal({ type: 'refund-intent', payment: p })}
                                className="px-3 py-1 rounded-lg bg-amber-600 hover:bg-amber-700 text-white font-semibold transition-colors"
                              >
                                Hoàn 100%
                              </button>
                            ) : (
                              '—'
                            )}
                          </td>
                          <td className="py-3.5 px-4 text-slate-400 tabular-nums">
                            {formatDateTime(p.updated_at)}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* REFUNDS */}
          {tab === 'refunds' && (
            <div className="space-y-4">
              <div className="flex flex-wrap gap-2">
                {[
                  ['', 'Tất cả'],
                  ['MANUAL_REVIEW', 'Cần chuyển tay'],
                  ['PENDING', 'Đang gửi cổng'],
                  ['FAILED', 'Thất bại'],
                  ['SUCCEEDED', 'Đã hoàn'],
                ].map(([val, label]) => (
                  <button
                    key={val}
                    type="button"
                    onClick={() => setRefundFilter(val)}
                    className={`px-3.5 py-2 rounded-xl text-xs font-semibold border transition-colors ${
                      refundFilter === val
                        ? 'bg-brand-600 text-white border-brand-600 shadow-2xs'
                        : 'bg-white dark:bg-slate-900 border-slate-200 dark:border-slate-800 text-slate-600 dark:text-slate-300 hover:border-brand-500'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
                <table className="w-full text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                      <th className="py-3.5 px-4">Mã</th>
                      <th className="py-3.5 px-4">Mã đơn / Cổng</th>
                      <th className="py-3.5 px-4">Số tiền</th>
                      <th className="py-3.5 px-4">Lý do</th>
                      <th className="py-3.5 px-4">Trạng thái</th>
                      <th className="py-3.5 px-4">Mã tham chiếu</th>
                      <th className="py-3.5 px-4">Xử lý</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                    {refunds.length === 0 ? (
                      <tr>
                        <td colSpan={7} className="py-10 text-center text-slate-400">
                          Không có yêu cầu hoàn tiền nào.
                        </td>
                      </tr>
                    ) : (
                      refunds.map((r) => (
                        <tr
                          key={r.id}
                          className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40 transition-colors"
                        >
                          <td className="py-3.5 px-4 font-mono font-bold tabular-nums">
                            {shortCode(r.id)}
                          </td>
                          <td className="py-3.5 px-4">
                            <div>{r.order_code || '—'}</div>
                            <div className="text-slate-400">{r.provider}</div>
                          </td>
                          <td className="py-3.5 px-4 font-bold tabular-nums">
                            {money(r.amount)} ({r.percent}%)
                          </td>
                          <td className="py-3.5 px-4 max-w-xs">{r.reason}</td>
                          <td className="py-3.5 px-4">
                            <StatusBadge status={r.status} />
                          </td>
                          <td className="py-3.5 px-4 font-mono">{r.provider_ref || '—'}</td>
                          <td className="py-3.5 px-4">
                            {r.status !== 'SUCCEEDED' ? (
                              <div className="flex items-center gap-1.5">
                                <button
                                  type="button"
                                  onClick={() => {
                                    setModalInput('');
                                    setActiveModal({ type: 'resolve-refund-ok', refund: r });
                                  }}
                                  className="px-2.5 py-1 rounded-lg bg-emerald-600 hover:bg-emerald-700 text-white font-semibold transition-colors"
                                >
                                  Đã chuyển
                                </button>
                                {r.status !== 'FAILED' && (
                                  <button
                                    type="button"
                                    onClick={() =>
                                      setActiveModal({ type: 'resolve-refund-fail', refund: r })
                                    }
                                    className="px-2.5 py-1 rounded-lg bg-rose-50 hover:bg-rose-100 text-rose-700 border border-rose-200 font-semibold transition-colors"
                                  >
                                    Thất bại
                                  </button>
                                )}
                              </div>
                            ) : (
                              '—'
                            )}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* DELETIONS */}
          {tab === 'deletions' && (
            <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
              <table className="w-full text-left border-collapse text-xs">
                <thead>
                  <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                    <th className="py-3.5 px-4">Người dùng</th>
                    <th className="py-3.5 px-4">Trạng thái</th>
                    <th className="py-3.5 px-4">Yêu cầu lúc</th>
                    <th className="py-3.5 px-4">Xóa dữ liệu sau</th>
                    <th className="py-3.5 px-4">Đã xóa lúc</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                  {deletions.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="py-10 text-center text-slate-400">
                        Chưa có yêu cầu xóa tài khoản nào.
                      </td>
                    </tr>
                  ) : (
                    deletions.map((d, i) => (
                      <tr key={i} className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40">
                        <td className="py-3.5 px-4 font-mono tabular-nums">{shortCode(d.user_id)}</td>
                        <td className="py-3.5 px-4">
                          <StatusBadge status={d.status} />
                        </td>
                        <td className="py-3.5 px-4 tabular-nums">{formatDateTime(d.requested_at)}</td>
                        <td className="py-3.5 px-4 tabular-nums">{formatDateTime(d.purge_after)}</td>
                        <td className="py-3.5 px-4 tabular-nums">{formatDateTime(d.completed_at)}</td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          )}

          {/* AUDIT */}
          {tab === 'audit' && (
            <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
              <table className="w-full text-left border-collapse text-xs">
                <thead>
                  <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                    <th className="py-3.5 px-4">#</th>
                    <th className="py-3.5 px-4">Thời gian</th>
                    <th className="py-3.5 px-4">Người thực hiện</th>
                    <th className="py-3.5 px-4">Hành động</th>
                    <th className="py-3.5 px-4">Đối tượng</th>
                    <th className="py-3.5 px-4">Chi tiết</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                  {audits.length === 0 ? (
                    <tr>
                      <td colSpan={6} className="py-10 text-center text-slate-400">
                        Chưa có bản ghi nhật ký nào.
                      </td>
                    </tr>
                  ) : (
                    audits.map((a) => (
                      <tr key={a.id} className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40">
                        <td className="py-3.5 px-4 text-slate-400 tabular-nums">{a.id}</td>
                        <td className="py-3.5 px-4 whitespace-nowrap tabular-nums">
                          {formatDateTime(a.created_at)}
                        </td>
                        <td className="py-3.5 px-4 font-mono tabular-nums">
                          {shortCode(a.actor_id)}
                        </td>
                        <td className="py-3.5 px-4 font-mono font-bold text-brand-600 dark:text-brand-400">
                          {a.action}
                        </td>
                        <td className="py-3.5 px-4">
                          {a.target_type} {shortCode(a.target_id)}
                        </td>
                        <td className="py-3.5 px-4 font-mono text-[11px] text-slate-500 max-w-md truncate">
                          {JSON.stringify(a.details)}
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          )}
        </main>
      </div>

      {/* Confirmation Modals */}
      <Modal
        open={Boolean(activeModal)}
        title={
          activeModal?.type === 'approve-sub'
            ? 'Duyệt hồ sơ lên server'
            : activeModal?.type === 'reject-sub'
            ? 'Từ chối hồ sơ đăng ký'
            : activeModal?.type === 'revoke-role'
            ? 'Thu hồi quyền tài khoản'
            : activeModal?.type === 'refund-intent'
            ? 'Xác nhận hoàn tiền 100%'
            : activeModal?.type === 'resolve-refund-ok'
            ? 'Ghi nhận đã chuyển tiền hoàn'
            : 'Đánh dấu hoàn tiền thất bại'
        }
        onClose={() => setActiveModal(null)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setActiveModal(null)}
              className="px-4 py-2 rounded-xl text-xs font-semibold border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            >
              Hủy
            </button>
            <button
              type="button"
              disabled={modalBusy}
              onClick={async () => {
                setModalBusy(true);
                try {
                  if (activeModal.type === 'approve-sub') {
                    await api.post(`/admin/submissions/${activeModal.sub.id}/approve`, {
                      note: modalInput.trim(),
                    });
                    const b = await api.get('/admin/branches');
                    setBranches(Array.isArray(b) ? b : []);
                    pushToast(`Đã duyệt "${activeModal.sub.name}" lên hệ thống.`);
                  } else if (activeModal.type === 'reject-sub') {
                    if (!modalInput.trim()) throw new Error('Vui lòng nhập lý do từ chối.');
                    await api.post(`/admin/submissions/${activeModal.sub.id}/reject`, {
                      reason: modalInput.trim(),
                    });
                    pushToast('Đã từ chối hồ sơ.');
                  } else if (activeModal.type === 'revoke-role') {
                    await api.delete('/admin/roles', {
                      data: {
                        userId: activeModal.user.id,
                        role: activeModal.roleObj.role,
                        ...(activeModal.roleObj.branchId
                          ? { branchId: activeModal.roleObj.branchId }
                          : {}),
                      },
                    });
                    pushToast('Đã thu hồi quyền.');
                  } else if (activeModal.type === 'refund-intent') {
                    await api.post(`/admin/payment-intents/${activeModal.payment.id}/refund`);
                    pushToast('Đã tạo lệnh hoàn tiền 100%.');
                  } else if (activeModal.type === 'resolve-refund-ok') {
                    if (!modalInput.trim()) throw new Error('Vui lòng nhập mã giao dịch tham chiếu.');
                    await api.post(`/admin/refunds/${activeModal.refund.id}/resolve`, {
                      outcome: 'SUCCEEDED',
                      providerRef: modalInput.trim(),
                    });
                    pushToast('Đã ghi nhận hoàn tiền thành công.');
                  } else if (activeModal.type === 'resolve-refund-fail') {
                    await api.post(`/admin/refunds/${activeModal.refund.id}/resolve`, {
                      outcome: 'FAILED',
                    });
                    pushToast('Đã đánh dấu thất bại.');
                  }
                  setActiveModal(null);
                  loadTabData();
                } catch (err: any) {
                  pushToast(err.message, 'error');
                } finally {
                  setModalBusy(false);
                }
              }}
              className={`px-4 py-2 rounded-xl text-xs font-semibold text-white transition-colors ${
                activeModal?.type?.includes('reject') ||
                activeModal?.type?.includes('revoke') ||
                activeModal?.type?.includes('fail')
                  ? 'bg-rose-600 hover:bg-rose-700'
                  : 'bg-brand-600 hover:bg-brand-700'
              }`}
            >
              {modalBusy ? 'Đang xử lý...' : 'Xác nhận'}
            </button>
          </>
        }
      >
        {activeModal?.type === 'approve-sub' && (
          <>
            <p>
              Xác nhận duyệt <strong>{activeModal.sub.name}</strong> ({activeModal.sub.yards?.length || 0} sân con)? Cơ sở sẽ hiển thị công khai ngay lập tức và tự động cấp quyền Chủ sân.
            </p>
            <input
              value={modalInput}
              onChange={(e) => setModalInput(e.target.value)}
              placeholder="Ghi chú duyệt cho chủ sân..."
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 text-xs focus:outline-none focus:ring-2 focus:ring-brand-500"
            />
          </>
        )}
        {activeModal?.type === 'reject-sub' && (
          <>
            <p>
              Nhập lý do từ chối hồ sơ <strong>{activeModal.sub.name}</strong>:
            </p>
            <textarea
              rows={3}
              value={modalInput}
              onChange={(e) => setModalInput(e.target.value)}
              placeholder="Ví dụ: thiếu ảnh thực tế sân, địa chỉ chưa rõ ràng..."
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 text-xs focus:outline-none focus:ring-2 focus:ring-brand-500"
            />
          </>
        )}
        {activeModal?.type === 'revoke-role' && (
          <p>
            Xác nhận thu hồi quyền <strong>{activeModal.roleObj.role}</strong> của tài khoản{' '}
            <strong>{activeModal.user.identifier}</strong>?
          </p>
        )}
        {activeModal?.type === 'refund-intent' && (
          <p>
            Tạo lệnh hoàn 100% số tiền <strong className="tabular-nums">{money(activeModal.payment.amount)}</strong> cho{' '}
            <strong>{activeModal.payment.identifier}</strong>?
          </p>
        )}
        {activeModal?.type === 'resolve-refund-ok' && (
          <>
            <p>
              Khoản hoàn <strong className="tabular-nums">{money(activeModal.refund.amount)}</strong>. Nhập mã tham chiếu giao dịch chuyển khoản:
            </p>
            <input
              value={modalInput}
              onChange={(e) => setModalInput(e.target.value)}
              placeholder="Ví dụ: FT26330123456"
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 text-xs focus:outline-none focus:ring-2 focus:ring-brand-500"
            />
          </>
        )}
        {activeModal?.type === 'resolve-refund-fail' && (
          <p>Đánh dấu yêu cầu hoàn tiền {shortCode(activeModal.refund.id)} là thất bại?</p>
        )}
      </Modal>

      <ToastContainer
        toasts={toasts}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />
    </div>
  );
}

function UserRow({
  user,
  branches,
  onGrant,
  onRevoke,
}: {
  user: any;
  branches: any[];
  onGrant: (role: string, branchId: string) => Promise<void>;
  onRevoke: (roleObj: any) => void;
}) {
  const [role, setRole] = useState('branch_owner');
  const [branchId, setBranchId] = useState('');

  return (
    <tr className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40 transition-colors">
      <td className="py-3.5 px-4 font-bold text-slate-900 dark:text-white">{user.identifier}</td>
      <td className="py-3.5 px-4">{user.display_name}</td>
      <td className="py-3.5 px-4">
        <StatusBadge status={user.status} />
      </td>
      <td className="py-3.5 px-4">
        {user.roles?.length ? (
          <div className="flex flex-wrap gap-1.5">
            {user.roles.map((r: any, idx: number) => {
              const b = branches.find((x) => x.id === r.branchId);
              return (
                <button
                  key={idx}
                  type="button"
                  onClick={() => onRevoke(r)}
                  title="Bấm để thu hồi quyền"
                  className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-lg bg-rose-50 hover:bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300 ring-1 ring-inset ring-rose-600/20 font-semibold transition-colors"
                >
                  <span>
                    {r.role}
                    {b ? ` · ${b.name}` : ''}
                  </span>
                  <X className="w-3 h-3" />
                </button>
              );
            })}
          </div>
        ) : (
          <span className="text-slate-400">Người dùng thường</span>
        )}
      </td>
      <td className="py-3.5 px-4">
        {user.status === 'ACTIVE' ? (
          <div className="flex items-center gap-1.5">
            <select
              value={role}
              onChange={(e) => setRole(e.target.value)}
              className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-950 text-xs"
            >
              {['admin', 'support', 'branch_owner', 'branch_staff'].map((r) => (
                <option key={r} value={r}>
                  {r}
                </option>
              ))}
            </select>
            <select
              value={branchId}
              onChange={(e) => setBranchId(e.target.value)}
              className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-950 text-xs max-w-[140px]"
            >
              <option value="">(toàn hệ thống)</option>
              {branches.map((b) => (
                <option key={b.id} value={b.id}>
                  {b.name}
                </option>
              ))}
            </select>
            <button
              type="button"
              onClick={() => onGrant(role, branchId)}
              className="px-3 py-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-semibold transition-colors"
            >
              Cấp
            </button>
          </div>
        ) : (
          '—'
        )}
      </td>
      <td className="py-3.5 px-4 text-slate-400 whitespace-nowrap tabular-nums">
        {formatDateTime(user.created_at)}
      </td>
    </tr>
  );
}
