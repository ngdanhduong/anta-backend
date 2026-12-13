import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  CalendarDays,
  ClipboardList,
  Layers,
  PlusCircle,
  Lock,
  Unlock,
  ChevronLeft,
  ChevronRight,
  LogOut,
  Menu,
  X,
  Building2,
  Check,
  Ban,
  Upload,
  Plus,
  Trash2,
  ArrowLeft,
  Clock,
  BarChart3,
  MapPin,
  Search,
  Sparkles,
  AlertCircle,
} from 'lucide-react';
import { createScopedClient, tokenStore } from '../../lib/api';
import {
  dateInput,
  formatDate,
  formatDateTime,
  formatTime,
  money,
  remainingTime,
  shortCode,
} from '../../lib/format';
import { LoginView } from '../../components/LoginView';
import { StatusBadge } from '../../components/StatusBadge';
import { Modal } from '../../components/Modal';
import { ThemeToggle } from '../../components/ThemeToggle';
import { ToastContainer, ToastMessage } from '../../components/Toast';

type OwnerView = 'schedule' | 'bookings' | 'detail' | 'courts' | 'submit-branch' | 'stats';

export function OwnerPortal() {
  const [authed, setAuthed] = useState<boolean>(() => Boolean(tokenStore.get('owner', 'access')));
  const [me, setMe] = useState<any>(null);
  const [branches, setBranches] = useState<any[]>([]);
  const [currentBranch, setCurrentBranch] = useState<string | null>(() =>
    tokenStore.get('owner', 'branch')
  );
  const [sports, setSports] = useState<any[]>([]);
  const [stats, setStats] = useState<any>(null);

  const [view, setView] = useState<OwnerView>('schedule');
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [toasts, setToasts] = useState<ToastMessage[]>([]);

  // Schedule state
  const [schedDate, setSchedDate] = useState<string>(() => dateInput(new Date()));
  const [schedSportId, setSchedSportId] = useState<string>('');
  const [scheduleData, setScheduleData] = useState<any>(null);

  // Bookings state
  const [bookingList, setBookingList] = useState<any>({ items: [], total: 0, page: 1, pageSize: 20 });
  const [bookingFilters, setBookingFilters] = useState({ q: '', status: '', source: '', page: 1 });
  const [detailBooking, setDetailBooking] = useState<any>(null);

  // Courts & Submissions state
  const [courtsData, setCourtsData] = useState<any>(null);
  const [mySubmissions, setMySubmissions] = useState<any[]>([]);

  // Modals
  const [blockModalOpen, setBlockModalOpen] = useState(false);
  const [blockForm, setBlockForm] = useState({ courtId: '', start: '10:00', end: '12:00', reason: '' });
  const [releaseBlockTarget, setReleaseBlockTarget] = useState<any>(null);
  const [rejectReason, setRejectReason] = useState('');
  const [rejectTarget, setRejectTarget] = useState<any>(null);

  const pushToast = useCallback((text: string, type: 'success' | 'error' = 'success') => {
    const id = Date.now() + Math.random();
    setToasts((prev) => [...prev, { id, text, type }]);
    setTimeout(() => setToasts((prev) => prev.filter((t) => t.id !== id)), 4000);
  }, []);

  const api = useMemo(
    () =>
      createScopedClient('owner', () => {
        setAuthed(false);
        setMe(null);
      }),
    []
  );

  const syncBranches = useCallback(async () => {
    const list: any = await api.get('/owner/branches');
    const arr = Array.isArray(list) ? list : [];
    setBranches(arr);
    if (!arr.length) {
      setCurrentBranch(null);
      return null;
    }
    const saved = tokenStore.get('owner', 'branch');
    const chosen = saved && arr.some((b) => b.id === saved) ? saved : arr[0].id;
    setCurrentBranch(chosen);
    tokenStore.set('owner', 'branch', chosen);
    return chosen;
  }, [api]);

  const refreshStats = useCallback(
    async (branchId: string | null) => {
      if (!branchId) return;
      try {
        const s = await api.get('/owner/bookings/stats', { params: { branchId } });
        setStats(s);
      } catch {
        // best effort
      }
    },
    [api]
  );

  const bootstrap = useCallback(async () => {
    try {
      const [profile, sportList] = await Promise.all([
        api.get('/users/me'),
        api.get('/public/sports').catch(() => []),
      ]);
      setMe(profile);
      setSports(Array.isArray(sportList) ? sportList : []);
      const activeBranch = await syncBranches();
      setAuthed(true);
      if (activeBranch) {
        refreshStats(activeBranch);
        setView('schedule');
      } else {
        setView('submit-branch');
      }
    } catch (err) {
      tokenStore.clear('owner');
      setAuthed(false);
      throw err;
    }
  }, [api, syncBranches, refreshStats]);

  useEffect(() => {
    if (tokenStore.get('owner', 'access')) {
      bootstrap().catch(() => {});
    }
  }, [bootstrap]);

  const loadViewData = useCallback(async () => {
    if (!authed) return;
    try {
      if (view === 'schedule' && currentBranch) {
        const data = await api.get('/owner/courts/schedule', {
          params: {
            branchId: currentBranch,
            date: schedDate,
            ...(schedSportId ? { sportId: schedSportId } : {}),
          },
        });
        setScheduleData(data);
      } else if ((view === 'bookings' || view === 'stats') && currentBranch) {
        const [s, list] = await Promise.all([
          api.get('/owner/bookings/stats', { params: { branchId: currentBranch } }),
          api.get('/owner/bookings', {
            params: {
              branchId: currentBranch,
              page: bookingFilters.page,
              ...(bookingFilters.q ? { q: bookingFilters.q } : {}),
              ...(bookingFilters.status ? { status: bookingFilters.status } : {}),
              ...(bookingFilters.source ? { source: bookingFilters.source } : {}),
            },
          }),
        ]);
        setStats(s);
        setBookingList(list || { items: [], total: 0, page: 1, pageSize: 20 });
      } else if (view === 'courts' && currentBranch) {
        const data = await api.get(`/owner/branches/${currentBranch}/courts`);
        setCourtsData(data);
      } else if (view === 'submit-branch') {
        const subs = await api.get('/owner/submissions');
        setMySubmissions(Array.isArray(subs) ? subs : []);
      }
    } catch (err: any) {
      pushToast(err.message, 'error');
    }
  }, [authed, view, currentBranch, schedDate, schedSportId, bookingFilters, api, pushToast]);

  useEffect(() => {
    loadViewData();
  }, [loadViewData]);

  const openDetail = async (id: string) => {
    try {
      const row = await api.get(`/owner/bookings/${id}`);
      setDetailBooking(row);
      setView('detail');
    } catch (err: any) {
      pushToast(err.message, 'error');
    }
  };

  const handleLogin = async (identifier: string, password: string) => {
    const tokens: any = await api.post('/public/auth/login', {
      identifier,
      password,
      deviceId: 'owner-portal',
    });
    tokenStore.set('owner', 'access', tokens.accessToken);
    tokenStore.set('owner', 'refresh', tokens.refreshToken);
    await bootstrap();
  };

  const handleLogout = async () => {
    try {
      await api.post('/auth/logout');
    } catch {
      // ignore
    }
    tokenStore.clear('owner');
    setAuthed(false);
    setMe(null);
  };

  if (!authed) {
    return <LoginView roleType="owner" onLogin={handleLogin} />;
  }

  const navItems: { id: OwnerView; label: string; icon: any; badge?: number }[] = [
    { id: 'schedule', label: 'Lịch sân', icon: CalendarDays },
    {
      id: 'bookings',
      label: 'Đơn đặt sân',
      icon: ClipboardList,
      badge: stats?.pendingConfirmation || 0,
    },
    { id: 'stats', label: 'Thống kê vận hành', icon: BarChart3 },
    { id: 'courts', label: 'Sân và giá', icon: Layers },
    { id: 'submit-branch', label: 'Đăng ký cơ sở mới', icon: PlusCircle },
  ];

  const shiftDate = (days: number) => {
    const d = new Date(schedDate + 'T00:00:00');
    d.setDate(d.getDate() + days);
    setSchedDate(dateInput(d));
  };

  return (
    <div className="min-h-screen flex bg-slate-50 dark:bg-slate-950 text-slate-900 dark:text-slate-100">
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
            <div className="w-9 h-9 rounded-xl bg-gradient-to-br from-brand-500 to-emerald-500 flex items-center justify-center text-white font-extrabold shadow-sm shadow-brand-500/25">
              A
            </div>
            <div>
              <div className="font-extrabold text-sm leading-tight text-slate-900 dark:text-white">
                Kênh Chủ Sân
              </div>
              <div className="text-[11px] font-medium text-slate-400">Anta Partner Portal</div>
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

        {/* Branch Selector */}
        <div className="p-4 border-b border-slate-100 dark:border-slate-800 bg-slate-50/50 dark:bg-slate-950/30">
          <label
            htmlFor="owner-branch-select"
            className="flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wider text-slate-400 mb-1.5 px-1"
          >
            <Building2 className="w-3.5 h-3.5 text-brand-500" />
            Chi nhánh đang quản lý
          </label>
          <select
            id="owner-branch-select"
            disabled={!branches.length}
            value={currentBranch || ''}
            onChange={(e) => {
              const val = e.target.value || null;
              setCurrentBranch(val);
              if (val) tokenStore.set('owner', 'branch', val);
              refreshStats(val);
            }}
            className="w-full px-3 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 text-xs font-semibold text-slate-800 dark:text-slate-100 shadow-2xs focus:outline-none focus:ring-2 focus:ring-brand-500 transition-colors"
          >
            {branches.length === 0 ? (
              <option value="">Chưa có cơ sở được duyệt</option>
            ) : (
              branches.map((b) => (
                <option key={b.id} value={b.id}>
                  {b.name}
                </option>
              ))
            )}
          </select>
        </div>

        <nav className="flex-1 overflow-y-auto p-3.5 space-y-1">
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = view === item.id || (item.id === 'bookings' && view === 'detail');
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setView(item.id);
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
                {item.badge && item.badge > 0 ? (
                  <span className="px-2 py-0.5 rounded-full text-[11px] font-bold bg-amber-500 text-white tabular-nums">
                    {item.badge}
                  </span>
                ) : null}
              </button>
            );
          })}
        </nav>

        <div className="p-4 border-t border-slate-100 dark:border-slate-800 space-y-3 bg-slate-50/40 dark:bg-slate-950/20">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-full bg-brand-100 dark:bg-brand-900/80 text-brand-700 dark:text-brand-200 font-bold text-sm flex items-center justify-center shrink-0 ring-1 ring-inset ring-brand-500/20">
              {(me?.displayName || me?.identifier || 'O').charAt(0).toUpperCase()}
            </div>
            <div className="min-w-0 flex-1">
              <div className="text-xs font-bold text-slate-900 dark:text-white truncate">
                {me?.displayName || 'Chủ sân'}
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
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => setSidebarOpen(true)}
              aria-label="Mở thanh điều hướng"
              className="lg:hidden p-2 rounded-xl border border-slate-200 dark:border-slate-800 text-slate-600 dark:text-slate-300"
            >
              <Menu className="w-4 h-4" />
            </button>
            <h1 className="text-base lg:text-lg font-extrabold text-slate-900 dark:text-white">
              {navItems.find((n) => n.id === view)?.label || 'Chi tiết đơn đặt'}
            </h1>
          </div>
          <ThemeToggle />
        </header>

        <main className="flex-1 p-4 lg:p-8 max-w-7xl w-full mx-auto space-y-6">
          {/* Empty Branch Guard */}
          {!currentBranch && view !== 'submit-branch' && (
            <div className="p-8 sm:p-10 rounded-3xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card text-center max-w-lg mx-auto space-y-4">
              <div className="w-14 h-14 rounded-2xl bg-brand-50 dark:bg-brand-950/80 text-brand-600 dark:text-brand-400 flex items-center justify-center mx-auto ring-1 ring-inset ring-brand-500/20">
                <Building2 className="w-7 h-7" />
              </div>
              <h2 className="text-lg font-bold text-slate-900 dark:text-white">
                Tài khoản chưa có cơ sở được duyệt
              </h2>
              <p className="text-sm text-slate-500 dark:text-slate-400 leading-relaxed">
                Bạn có thể gửi hồ sơ đăng ký cơ sở mới ngay bây giờ. Sau khi Admin phê duyệt, cơ sở sẽ tự động hiển thị tại thanh chọn chi nhánh.
              </p>
              <button
                type="button"
                onClick={() => setView('submit-branch')}
                className="inline-flex items-center gap-2 px-5 py-2.5 rounded-xl bg-brand-600 hover:bg-brand-700 text-white text-xs font-semibold shadow-sm transition-colors"
              >
                <Plus className="w-4 h-4" /> Đăng ký cơ sở mới ngay
              </button>
            </div>
          )}

          {/* SCHEDULE VIEW */}
          {view === 'schedule' && currentBranch && scheduleData && (
            <div className="space-y-5">
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div>
                  <h2 className="text-xl font-extrabold text-slate-900 dark:text-white">
                    {scheduleData.branch?.name}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400 flex items-center gap-1.5 tabular-nums">
                    <Clock className="w-3.5 h-3.5 text-brand-500" />
                    Giờ hoạt động: {String(scheduleData.branch?.openingHour).padStart(2, '0')}:00 –{' '}
                    {String(scheduleData.branch?.closingHour).padStart(2, '0')}:00
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    setBlockForm({
                      courtId: scheduleData.courts?.[0]?.court_id || '',
                      start: '10:00',
                      end: '12:00',
                      reason: '',
                    });
                    setBlockModalOpen(true);
                  }}
                  className="inline-flex items-center gap-2 px-4 py-2.5 rounded-xl bg-slate-900 hover:bg-slate-800 dark:bg-brand-600 dark:hover:bg-brand-700 text-white text-xs font-semibold shadow-sm transition-colors"
                >
                  <Lock className="w-3.5 h-3.5" /> Khóa khung giờ bảo trì
                </button>
              </div>

              {/* Date & Sport Controls */}
              <div className="p-4 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-center gap-2 flex-wrap">
                  <button
                    type="button"
                    onClick={() => shiftDate(-1)}
                    aria-label="Ngày trước"
                    className="p-2 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                  >
                    <ChevronLeft className="w-4 h-4" />
                  </button>
                  <button
                    type="button"
                    onClick={() => setSchedDate(dateInput(new Date()))}
                    className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 text-xs font-semibold hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                  >
                    Hôm nay
                  </button>
                  <button
                    type="button"
                    onClick={() => shiftDate(1)}
                    aria-label="Ngày tiếp theo"
                    className="p-2 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                  >
                    <ChevronRight className="w-4 h-4" />
                  </button>
                  <input
                    type="date"
                    value={schedDate}
                    onChange={(e) => setSchedDate(e.target.value)}
                    className="px-3.5 py-1.5 rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 text-xs font-semibold tabular-nums focus:outline-none focus:ring-2 focus:ring-brand-500"
                  />
                </div>

                <div className="flex items-center gap-1.5 flex-wrap">
                  <button
                    type="button"
                    onClick={() => setSchedSportId('')}
                    className={`px-3.5 py-1.5 rounded-xl text-xs font-semibold transition-colors ${
                      !schedSportId
                        ? 'bg-brand-600 text-white shadow-2xs'
                        : 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300 hover:bg-slate-200/70 dark:hover:bg-slate-700'
                    }`}
                  >
                    Tất cả ({scheduleData.courts?.length || 0})
                  </button>
                  {[
                    ...new Map(
                      (scheduleData.courts || []).map((c: any) => [c.sport_id, c.sport_name])
                    ).entries(),
                  ].map(([id, name]: any) => (
                    <button
                      key={id}
                      type="button"
                      onClick={() => setSchedSportId(id)}
                      className={`px-3.5 py-1.5 rounded-xl text-xs font-semibold transition-colors ${
                        schedSportId === id
                          ? 'bg-brand-600 text-white shadow-2xs'
                          : 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300 hover:bg-slate-200/70 dark:hover:bg-slate-700'
                      }`}
                    >
                      {name}
                    </button>
                  ))}
                </div>
              </div>

              {/* Timeline Grid */}
              <ScheduleTimeline
                data={scheduleData}
                onSelectBooking={(id) => openDetail(id)}
                onSelectBlock={(blk) => setReleaseBlockTarget(blk)}
              />
            </div>
          )}

          {/* BOOKINGS & STATS VIEW */}
          {(view === 'bookings' || view === 'stats') && currentBranch && (
            <div className="space-y-5">
              {stats && (
                <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
                  {[
                    {
                      label: 'Chờ chủ sân xác nhận',
                      val: stats.pendingConfirmation,
                      accent: 'text-amber-600 dark:text-amber-400',
                      ring: 'border-amber-200/70 dark:border-amber-900/50',
                    },
                    {
                      label: 'Lượt đặt hôm nay',
                      val: stats.today,
                      accent: 'text-brand-600 dark:text-brand-400',
                      ring: 'border-brand-200/70 dark:border-brand-900/50',
                    },
                    {
                      label: 'Đơn sắp tới',
                      val: stats.upcoming,
                      accent: 'text-sky-600 dark:text-sky-400',
                      ring: 'border-slate-200/90 dark:border-slate-800',
                    },
                    {
                      label: 'Đã hủy tuần này',
                      val: stats.cancelledThisWeek,
                      accent: 'text-rose-600 dark:text-rose-400',
                      ring: 'border-slate-200/90 dark:border-slate-800',
                    },
                  ].map((s) => (
                    <div
                      key={s.label}
                      className={`p-5 rounded-2xl bg-white dark:bg-slate-900 border ${s.ring} shadow-card`}
                    >
                      <div className="text-xs text-slate-500 dark:text-slate-400 font-medium">
                        {s.label}
                      </div>
                      <div className={`mt-2 text-2xl sm:text-3xl font-extrabold tabular-nums ${s.accent}`}>
                        {s.val ?? 0}
                      </div>
                    </div>
                  ))}
                </div>
              )}

              {/* Filters */}
              <div className="p-4 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card flex flex-wrap items-center gap-3">
                <div className="relative flex-1 min-w-[220px]">
                  <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
                  <input
                    value={bookingFilters.q}
                    onChange={(e) => setBookingFilters((f) => ({ ...f, q: e.target.value, page: 1 }))}
                    placeholder="Tìm tên khách, SĐT hoặc mã đơn..."
                    className="w-full pl-10 pr-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 text-xs focus:outline-none focus:ring-2 focus:ring-brand-500 transition-colors"
                  />
                </div>
                <select
                  value={bookingFilters.status}
                  onChange={(e) => setBookingFilters((f) => ({ ...f, status: e.target.value, page: 1 }))}
                  className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 text-xs font-medium focus:outline-none focus:ring-2 focus:ring-brand-500"
                >
                  <option value="">Mọi trạng thái</option>
                  <option value="PENDING_OWNER_CONFIRMATION">Chờ xác nhận</option>
                  <option value="PENDING_PAYMENT">Chờ thanh toán</option>
                  <option value="CONFIRMED">Đã xác nhận</option>
                  <option value="CANCELLED">Đã hủy</option>
                </select>
                <select
                  value={bookingFilters.source}
                  onChange={(e) => setBookingFilters((f) => ({ ...f, source: e.target.value, page: 1 }))}
                  className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 text-xs font-medium focus:outline-none focus:ring-2 focus:ring-brand-500"
                >
                  <option value="">Mọi nguồn</option>
                  <option value="APP">App Anta</option>
                  <option value="COUNTER">Tại quầy</option>
                </select>
              </div>

              <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-x-auto">
                <table className="w-full text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 dark:border-slate-800 bg-slate-50/80 dark:bg-slate-950/60 text-slate-500 font-bold uppercase tracking-wider text-[11px]">
                      <th className="py-3.5 px-4">Mã đơn</th>
                      <th className="py-3.5 px-4">Khách hàng</th>
                      <th className="py-3.5 px-4">Sân</th>
                      <th className="py-3.5 px-4">Ngày &amp; Giờ</th>
                      <th className="py-3.5 px-4">Tổng tiền</th>
                      <th className="py-3.5 px-4">Trạng thái</th>
                      <th className="py-3.5 px-4"></th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
                    {(bookingList.items || []).length === 0 ? (
                      <tr>
                        <td colSpan={7} className="py-10 text-center text-slate-400">
                          Không có đơn đặt sân nào khớp bộ lọc hiện tại.
                        </td>
                      </tr>
                    ) : (
                      (bookingList.items || []).map((b: any) => (
                        <tr
                          key={b.id}
                          className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40 transition-colors"
                        >
                          <td className="py-3.5 px-4 font-mono font-bold text-slate-800 dark:text-slate-200 tabular-nums">
                            {shortCode(b.id)}
                          </td>
                          <td className="py-3.5 px-4">
                            <div className="font-semibold text-slate-900 dark:text-white">
                              {b.customer_name}
                            </div>
                            <div className="text-slate-400 tabular-nums">{b.customer_contact}</div>
                          </td>
                          <td className="py-3.5 px-4 font-medium">{b.yard_name}</td>
                          <td className="py-3.5 px-4 tabular-nums">
                            <div className="font-medium">{formatDate(b.starts_at)}</div>
                            <div className="text-slate-400">
                              {formatTime(b.starts_at)} – {formatTime(b.ends_at)}
                            </div>
                          </td>
                          <td className="py-3.5 px-4 font-bold text-slate-900 dark:text-white tabular-nums">
                            {money(b.amount)}
                          </td>
                          <td className="py-3.5 px-4">
                            <StatusBadge status={b.status} startsAt={b.starts_at} endsAt={b.ends_at} />
                          </td>
                          <td className="py-3.5 px-4 text-right">
                            <button
                              type="button"
                              onClick={() => openDetail(b.id)}
                              className="px-3 py-1.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:border-brand-500 hover:text-brand-600 dark:hover:text-brand-400 font-semibold transition-colors"
                            >
                              Chi tiết
                            </button>
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* BOOKING DETAIL VIEW */}
          {view === 'detail' && detailBooking && (
            <div className="space-y-5 animate-fadeIn">
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div>
                  <h2 className="text-xl font-extrabold tabular-nums">
                    Đơn đặt #{shortCode(detailBooking.id)}
                  </h2>
                  <p className="text-xs text-slate-500 tabular-nums">
                    Đặt lúc {formatDateTime(detailBooking.created_at)}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setView('bookings')}
                  className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold transition-colors"
                >
                  <ArrowLeft className="w-3.5 h-3.5" /> Quay lại danh sách
                </button>
              </div>

              <div className="grid lg:grid-cols-3 gap-6">
                <div className="lg:col-span-2 space-y-5">
                  <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card grid sm:grid-cols-2 gap-5 text-xs">
                    <div>
                      <span className="text-slate-400 font-medium">Sân thể thao</span>
                      <div className="mt-1 font-bold text-sm text-slate-900 dark:text-white">
                        {detailBooking.yard_name} ({detailBooking.sport_name})
                      </div>
                    </div>
                    <div>
                      <span className="text-slate-400 font-medium">Khung giờ chơi</span>
                      <div className="mt-1 font-bold text-sm text-slate-900 dark:text-white tabular-nums">
                        {formatDate(detailBooking.starts_at)} · {formatTime(detailBooking.starts_at)} –{' '}
                        {formatTime(detailBooking.ends_at)} ({detailBooking.hours}h)
                      </div>
                    </div>
                    <div>
                      <span className="text-slate-400 font-medium">Khách hàng</span>
                      <div className="mt-1 font-bold text-sm text-slate-900 dark:text-white">
                        {detailBooking.customer_name}
                      </div>
                    </div>
                    <div>
                      <span className="text-slate-400 font-medium">Liên hệ</span>
                      <div className="mt-1 font-bold text-sm text-slate-900 dark:text-white tabular-nums">
                        {detailBooking.customer_contact}
                      </div>
                    </div>
                  </div>

                  <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-3 text-xs tabular-nums">
                    <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                      Chi tiết thanh toán
                    </h3>
                    <div className="flex justify-between py-2 border-b border-slate-100 dark:border-slate-800">
                      <span className="text-slate-600 dark:text-slate-400">
                        Tiền thuê sân ({detailBooking.hours} giờ)
                      </span>
                      <strong className="text-slate-900 dark:text-white">
                        {money(detailBooking.courtAmount)}
                      </strong>
                    </div>
                    <div className="flex justify-between py-2 border-b border-slate-100 dark:border-slate-800">
                      <span className="font-semibold text-slate-700 dark:text-slate-300">Tổng cộng</span>
                      <strong className="text-base text-brand-600 dark:text-brand-400">
                        {money(detailBooking.amount)}
                      </strong>
                    </div>
                    <div className="flex justify-between py-1 text-slate-500">
                      <span>Đã thanh toán online</span>
                      <span className="font-semibold text-emerald-600 dark:text-emerald-400">
                        {money(detailBooking.paidAmount)}
                      </span>
                    </div>
                    <div className="flex justify-between py-1 text-slate-500">
                      <span>Còn phải thu tại sân</span>
                      <span className="font-semibold text-slate-800 dark:text-slate-200">
                        {money(detailBooking.outstanding)}
                      </span>
                    </div>
                  </div>
                </div>

                <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-4 h-fit">
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                    Trạng thái &amp; Xử lý
                  </h3>
                  <StatusBadge
                    status={detailBooking.status}
                    startsAt={detailBooking.starts_at}
                    endsAt={detailBooking.ends_at}
                  />
                  {detailBooking.status === 'PENDING_OWNER_CONFIRMATION' ? (
                    <div className="space-y-3 pt-2">
                      <div className="p-3.5 rounded-xl bg-amber-50 dark:bg-amber-950/50 border border-amber-200/80 dark:border-amber-800/70 text-xs text-amber-800 dark:text-amber-300 flex items-center gap-2.5">
                        <Clock className="w-4 h-4 shrink-0" />
                        <span>
                          {detailBooking.canConfirm
                            ? `Còn ${remainingTime(detailBooking.confirm_deadline_at)} để xác nhận.`
                            : 'Đã quá hạn xác nhận đơn.'}
                        </span>
                      </div>
                      <button
                        type="button"
                        disabled={!detailBooking.canConfirm}
                        onClick={async () => {
                          try {
                            await api.post(`/owner/bookings/${detailBooking.id}/confirm`);
                            pushToast('Đã xác nhận đơn đặt sân.');
                            refreshStats(currentBranch);
                            openDetail(detailBooking.id);
                          } catch (err: any) {
                            pushToast(err.message, 'error');
                          }
                        }}
                        className="w-full py-2.5 rounded-xl bg-emerald-600 hover:bg-emerald-700 disabled:opacity-50 text-white text-xs font-semibold flex items-center justify-center gap-1.5 shadow-sm transition-colors"
                      >
                        <Check className="w-4 h-4" /> Xác nhận đơn
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          setRejectReason('');
                          setRejectTarget(detailBooking);
                        }}
                        className="w-full py-2.5 rounded-xl bg-rose-50 hover:bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300 border border-rose-200 dark:border-rose-800 text-xs font-semibold flex items-center justify-center gap-1.5 transition-colors"
                      >
                        <Ban className="w-4 h-4" /> Từ chối &amp; Hoàn tiền
                      </button>
                    </div>
                  ) : (
                    <p className="text-xs text-slate-400">
                      Không có thao tác nào khả dụng ở trạng thái hiện tại.
                    </p>
                  )}
                </div>
              </div>
            </div>
          )}

          {/* COURTS MANAGEMENT */}
          {view === 'courts' && currentBranch && courtsData && (
            <CourtsSection
              data={courtsData}
              sports={sports}
              onSubmitAddYard={async (yard) => {
                await api.post('/owner/submissions', {
                  submissionType: 'ADD_YARDS',
                  targetBranchId: currentBranch,
                  name: courtsData.branch.name,
                  address: courtsData.branch.address,
                  yards: [yard],
                });
                pushToast('Đã gửi yêu cầu thêm sân con chờ Admin duyệt.');
                loadViewData();
              }}
            />
          )}

          {/* SUBMIT NEW BRANCH */}
          {view === 'submit-branch' && (
            <SubmitBranchSection
              api={api}
              sports={sports}
              submissions={mySubmissions}
              onSuccess={async () => {
                pushToast('Đã gửi hồ sơ đăng ký cơ sở mới! Chờ Admin phê duyệt.');
                await syncBranches();
                loadViewData();
              }}
              onError={(msg) => pushToast(msg, 'error')}
            />
          )}
        </main>
      </div>

      {/* Block Slot Modal */}
      <Modal
        open={blockModalOpen}
        title="Khóa khung giờ bảo trì / sự kiện"
        subtitle="Khung giờ bị khóa sẽ tự động ẩn khỏi ứng dụng đặt sân của khách hàng"
        onClose={() => setBlockModalOpen(false)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setBlockModalOpen(false)}
              className="px-4 py-2 rounded-xl text-xs font-semibold border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            >
              Hủy
            </button>
            <button
              type="button"
              onClick={async () => {
                try {
                  await api.post(`/owner/courts/${blockForm.courtId}/blocks`, {
                    startsAt: `${schedDate}T${blockForm.start}:00+07:00`,
                    endsAt: `${schedDate}T${blockForm.end}:00+07:00`,
                    reason: blockForm.reason.trim() || 'Bảo trì sân',
                  });
                  pushToast('Đã khóa khung giờ.');
                  setBlockModalOpen(false);
                  loadViewData();
                } catch (err: any) {
                  pushToast(err.message, 'error');
                }
              }}
              className="px-4 py-2 rounded-xl text-xs font-semibold bg-brand-600 hover:bg-brand-700 text-white transition-colors"
            >
              Khóa khung giờ
            </button>
          </>
        }
      >
        <div className="space-y-3.5 text-xs">
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Chọn sân
            </label>
            <select
              value={blockForm.courtId}
              onChange={(e) => setBlockForm((f) => ({ ...f, courtId: e.target.value }))}
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 focus:outline-none focus:ring-2 focus:ring-brand-500"
            >
              {(scheduleData?.courts || []).map((c: any) => (
                <option key={c.court_id} value={c.court_id}>
                  {c.name} ({c.sport_name})
                </option>
              ))}
            </select>
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
                Từ giờ
              </label>
              <input
                type="time"
                value={blockForm.start}
                onChange={(e) => setBlockForm((f) => ({ ...f, start: e.target.value }))}
                className="w-full px-3.5 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums focus:outline-none focus:ring-2 focus:ring-brand-500"
              />
            </div>
            <div>
              <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
                Đến giờ
              </label>
              <input
                type="time"
                value={blockForm.end}
                onChange={(e) => setBlockForm((f) => ({ ...f, end: e.target.value }))}
                className="w-full px-3.5 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums focus:outline-none focus:ring-2 focus:ring-brand-500"
              />
            </div>
          </div>
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Lý do khóa
            </label>
            <input
              value={blockForm.reason}
              onChange={(e) => setBlockForm((f) => ({ ...f, reason: e.target.value }))}
              placeholder="Ví dụ: Bảo trì đèn, thay lưới..."
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 focus:outline-none focus:ring-2 focus:ring-brand-500"
            />
          </div>
        </div>
      </Modal>

      {/* Release Block Modal */}
      <Modal
        open={Boolean(releaseBlockTarget)}
        title="Mở khóa khung giờ"
        onClose={() => setReleaseBlockTarget(null)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setReleaseBlockTarget(null)}
              className="px-4 py-2 rounded-xl text-xs font-semibold border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            >
              Đóng
            </button>
            <button
              type="button"
              onClick={async () => {
                try {
                  await api.delete(`/owner/blocks/${releaseBlockTarget.id}`);
                  pushToast('Đã mở khóa khung giờ.');
                  setReleaseBlockTarget(null);
                  loadViewData();
                } catch (err: any) {
                  pushToast(err.message, 'error');
                }
              }}
              className="px-4 py-2 rounded-xl text-xs font-semibold bg-rose-600 hover:bg-rose-700 text-white inline-flex items-center gap-1.5 transition-colors"
            >
              <Unlock className="w-3.5 h-3.5" /> Mở khóa
            </button>
          </>
        }
      >
        <p>
          Mở khóa khung giờ{' '}
          <strong className="tabular-nums">
            {formatTime(releaseBlockTarget?.starts_at)} – {formatTime(releaseBlockTarget?.ends_at)}
          </strong>
          ?
        </p>
        {releaseBlockTarget?.reason && (
          <p className="text-xs text-slate-500 bg-slate-50 dark:bg-slate-950 p-3 rounded-xl border border-slate-200/70 dark:border-slate-800">
            Lý do: {releaseBlockTarget.reason}
          </p>
        )}
      </Modal>

      {/* Reject Booking Modal */}
      <Modal
        open={Boolean(rejectTarget)}
        title="Từ chối đơn đặt sân"
        onClose={() => setRejectTarget(null)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setRejectTarget(null)}
              className="px-4 py-2 rounded-xl text-xs font-semibold border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            >
              Hủy
            </button>
            <button
              type="button"
              onClick={async () => {
                if (!rejectReason.trim()) {
                  pushToast('Vui lòng nhập lý do từ chối.', 'error');
                  return;
                }
                try {
                  await api.post(`/owner/bookings/${rejectTarget.id}/reject`, {
                    reason: rejectReason.trim(),
                  });
                  pushToast('Đã từ chối đơn và hoàn tiền cho khách.');
                  setRejectTarget(null);
                  refreshStats(currentBranch);
                  openDetail(rejectTarget.id);
                } catch (err: any) {
                  pushToast(err.message, 'error');
                }
              }}
              className="px-4 py-2 rounded-xl text-xs font-semibold bg-rose-600 hover:bg-rose-700 text-white transition-colors"
            >
              Xác nhận từ chối
            </button>
          </>
        }
      >
        <p>
          Khách hàng <strong>{rejectTarget?.customer_name}</strong> sẽ được hoàn lại toàn bộ{' '}
          <strong className="tabular-nums">{money(rejectTarget?.amount)}</strong>.
        </p>
        <textarea
          rows={3}
          value={rejectReason}
          onChange={(e) => setRejectReason(e.target.value)}
          placeholder="Nhập lý do từ chối (bắt buộc)..."
          className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 text-xs focus:outline-none focus:ring-2 focus:ring-brand-500"
        />
      </Modal>

      <ToastContainer
        toasts={toasts}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />
    </div>
  );
}

function ScheduleTimeline({
  data,
  onSelectBooking,
  onSelectBlock,
}: {
  data: any;
  onSelectBooking: (id: string) => void;
  onSelectBlock: (blk: any) => void;
}) {
  const opening = data.branch?.openingHour ?? 6;
  const closing = data.branch?.closingHour ?? 22;
  const hourPx = 56;
  const totalHours = Math.max(1, closing - opening);

  const minutesFromOpening = (iso: string) => {
    const d = new Date(iso);
    const local = new Date(
      d.toLocaleString('en-US', { timeZone: data.branch?.timezone || 'Asia/Ho_Chi_Minh' })
    );
    return (local.getHours() - opening) * 60 + local.getMinutes();
  };

  return (
    <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card overflow-hidden">
      <div className="overflow-x-auto">
        <div className="flex min-w-[640px]">
          {/* Time Ruler */}
          <div className="w-16 shrink-0 bg-slate-50/80 dark:bg-slate-950/60">
            <div className="h-14 border-b border-slate-200 dark:border-slate-800" />
            {Array.from({ length: totalHours }, (_, i) => (
              <div
                key={i}
                style={{ height: hourPx }}
                className="text-[11px] font-mono text-slate-400 pr-2.5 text-right pt-1.5 border-t border-slate-100 dark:border-slate-800/70 tabular-nums"
              >
                {String(opening + i).padStart(2, '0')}:00
              </div>
            ))}
          </div>

          {/* Court Columns */}
          {(data.courts || []).map((court: any) => {
            const courtBookings = (data.bookings || []).filter(
              (b: any) => b.yard_id === court.court_id
            );
            const courtBlocks = (data.blocks || []).filter(
              (b: any) => b.yard_id === court.court_id
            );

            return (
              <div
                key={court.court_id}
                className="flex-1 min-w-[175px] border-l border-slate-200/80 dark:border-slate-800"
              >
                <div className="h-14 px-3.5 flex flex-col justify-center border-b border-slate-200 dark:border-slate-800 bg-slate-50/50 dark:bg-slate-950/40">
                  <div className="text-xs font-bold text-slate-900 dark:text-white truncate">
                    {court.name}
                  </div>
                  <div className="text-[11px] text-slate-400 truncate">{court.sport_name}</div>
                </div>

                <div className="relative" style={{ height: totalHours * hourPx }}>
                  {Array.from({ length: totalHours }, (_, i) => (
                    <div
                      key={i}
                      style={{ top: i * hourPx, height: hourPx }}
                      className="absolute inset-x-0 border-t border-slate-100 dark:border-slate-800/70 pointer-events-none"
                    />
                  ))}

                  {courtBookings.map((b: any) => {
                    const top = (Math.max(0, minutesFromOpening(b.starts_at)) / 60) * hourPx;
                    const height = Math.max(
                      30,
                      ((minutesFromOpening(b.ends_at) - minutesFromOpening(b.starts_at)) / 60) *
                        hourPx -
                        4
                    );
                    const isConfirmed = b.status === 'CONFIRMED';
                    return (
                      <button
                        key={b.id}
                        type="button"
                        onClick={() => onSelectBooking(b.id)}
                        style={{ top: top + 2, height }}
                        className={`absolute inset-x-1.5 rounded-xl px-2.5 py-1.5 text-left border shadow-2xs transition-opacity hover:opacity-90 overflow-hidden flex flex-col justify-center ${
                          isConfirmed
                            ? 'bg-emerald-50 border-emerald-300/90 text-emerald-950 dark:bg-emerald-950/90 dark:border-emerald-700 dark:text-emerald-100'
                            : 'bg-amber-50 border-amber-300/90 text-amber-950 dark:bg-amber-950/90 dark:border-amber-700 dark:text-amber-100'
                        }`}
                      >
                        <div className="text-xs font-bold truncate">
                          {b.customer_name || b.customer_contact}
                        </div>
                        <div className="text-[10px] opacity-80 tabular-nums">
                          {formatTime(b.starts_at)} – {formatTime(b.ends_at)}
                        </div>
                      </button>
                    );
                  })}

                  {courtBlocks.map((blk: any) => {
                    const top = (Math.max(0, minutesFromOpening(blk.starts_at)) / 60) * hourPx;
                    const height = Math.max(
                      30,
                      ((minutesFromOpening(blk.ends_at) - minutesFromOpening(blk.starts_at)) / 60) *
                        hourPx -
                        4
                    );
                    return (
                      <button
                        key={blk.id}
                        type="button"
                        onClick={() => onSelectBlock(blk)}
                        style={{ top: top + 2, height }}
                        className="absolute inset-x-1.5 rounded-xl px-2.5 py-1.5 text-left bg-slate-200/90 dark:bg-slate-800 border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-200 flex flex-col justify-center overflow-hidden hover:opacity-90 transition-opacity"
                      >
                        <div className="inline-flex items-center gap-1 text-xs font-bold truncate">
                          <Lock className="w-3 h-3 shrink-0" />
                          <span>Đã khóa</span>
                        </div>
                        <div className="text-[10px] opacity-75 truncate tabular-nums">
                          {formatTime(blk.starts_at)} – {formatTime(blk.ends_at)}
                        </div>
                      </button>
                    );
                  })}
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {/* Legend */}
      <div className="px-5 py-3 bg-slate-50/80 dark:bg-slate-950/60 border-t border-slate-200 dark:border-slate-800 flex flex-wrap items-center gap-5 text-xs text-slate-500">
        <span className="inline-flex items-center gap-2">
          <i className="w-2.5 h-2.5 rounded-full bg-emerald-500" /> Đã xác nhận
        </span>
        <span className="inline-flex items-center gap-2">
          <i className="w-2.5 h-2.5 rounded-full bg-amber-500" /> Chờ xác nhận / Thanh toán
        </span>
        <span className="inline-flex items-center gap-2">
          <i className="w-2.5 h-2.5 rounded-full bg-slate-400" /> Đã khóa bảo trì (bấm để mở)
        </span>
      </div>
    </div>
  );
}

function CourtsSection({
  data,
  sports,
  onSubmitAddYard,
}: {
  data: any;
  sports: any[];
  onSubmitAddYard: (yard: { name: string; sportId: string; hourlyPrice: number }) => Promise<void>;
}) {
  const sportOpts = sports.length
    ? sports
    : [
        { id: 'sp-pickleball', name: 'Pickleball' },
        { id: 'sp-badminton', name: 'Cầu lông' },
        { id: 'sp-football', name: 'Bóng đá mini' },
      ];
  const [name, setName] = useState(`Sân ${(data.courts?.length || 0) + 1}`);
  const [sportId, setSportId] = useState(sportOpts[0]?.id || 'sp-pickleball');
  const [hourlyPrice, setHourlyPrice] = useState(200000);
  const [busy, setBusy] = useState(false);

  return (
    <div className="grid lg:grid-cols-2 gap-6">
      <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-4">
        <div className="flex items-center justify-between">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white">
            Sân đang hoạt động ({data.courts?.length || 0})
          </h3>
          <span className="text-xs text-slate-400">Giá niêm yết theo giờ</span>
        </div>
        <div className="divide-y divide-slate-100 dark:divide-slate-800 text-xs">
          {(data.courts || []).map((c: any) => (
            <div key={c.id || c.court_id} className="py-3.5 flex items-center justify-between gap-3">
              <div>
                <div className="font-bold text-sm text-slate-900 dark:text-white">{c.name}</div>
                <div className="text-slate-400 mt-0.5">{c.sport_name}</div>
              </div>
              <div className="font-extrabold text-brand-600 dark:text-brand-400 tabular-nums">
                {money(c.hourly_price)} / giờ
              </div>
            </div>
          ))}
        </div>
      </div>

      <div className="space-y-6">
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            setBusy(true);
            try {
              await onSubmitAddYard({ name: name.trim(), sportId, hourlyPrice: Number(hourlyPrice) });
              setName(`Sân ${(data.courts?.length || 0) + 2}`);
            } finally {
              setBusy(false);
            }
          }}
          className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-4 text-xs"
        >
          <h3 className="text-sm font-bold text-slate-900 dark:text-white">
            Đăng ký thêm sân con mới
          </h3>
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Tên sân con
            </label>
            <input
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 focus:outline-none focus:ring-2 focus:ring-brand-500"
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
                Môn thể thao
              </label>
              <select
                value={sportId}
                onChange={(e) => setSportId(e.target.value)}
                className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 focus:outline-none focus:ring-2 focus:ring-brand-500"
              >
                {sportOpts.map((s) => (
                  <option key={s.id} value={s.id}>
                    {s.name}
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
                Giá thuê / giờ (đ)
              </label>
              <input
                type="number"
                min={10000}
                step={10000}
                required
                value={hourlyPrice}
                onChange={(e) => setHourlyPrice(Number(e.target.value))}
                className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums focus:outline-none focus:ring-2 focus:ring-brand-500"
              />
            </div>
          </div>
          <button
            type="submit"
            disabled={busy}
            className="w-full py-2.5 rounded-xl bg-brand-600 hover:bg-brand-700 disabled:opacity-60 text-white font-semibold shadow-sm transition-colors"
          >
            {busy ? 'Đang gửi...' : 'Gửi yêu cầu thêm sân chờ Admin duyệt'}
          </button>
        </form>

        <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-3 text-xs">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white">
            Yêu cầu thêm sân đã gửi ({data.submissions?.length || 0})
          </h3>
          {(data.submissions || []).length === 0 ? (
            <p className="text-slate-400">Chưa có yêu cầu thêm sân nào.</p>
          ) : (
            (data.submissions || []).map((s: any) => (
              <div
                key={s.id}
                className="p-3.5 rounded-xl bg-slate-50 dark:bg-slate-950 border border-slate-200/80 dark:border-slate-800 space-y-1.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <strong className="text-slate-800 dark:text-slate-200">
                    {s.yards?.map((y: any) => y.name).join(', ')}
                  </strong>
                  <StatusBadge status={s.status} />
                </div>
                <div className="text-slate-400 tabular-nums">Gửi lúc {formatDateTime(s.created_at)}</div>
              </div>
            ))
          )}
        </div>
      </div>
    </div>
  );
}

function SubmitBranchSection({
  api,
  sports,
  submissions,
  onSuccess,
  onError,
}: {
  api: any;
  sports: any[];
  submissions: any[];
  onSuccess: () => Promise<void>;
  onError: (msg: string) => void;
}) {
  const sportOpts = sports.length
    ? sports
    : [
        { id: 'sp-pickleball', name: 'Pickleball' },
        { id: 'sp-badminton', name: 'Cầu lông' },
        { id: 'sp-football', name: 'Bóng đá mini' },
      ];

  const [name, setName] = useState('');
  const [address, setAddress] = useState('');
  const [lat, setLat] = useState('21.0285');
  const [lng, setLng] = useState('105.8542');
  const [openingHour, setOpeningHour] = useState(6);
  const [closingHour, setClosingHour] = useState(22);
  const [description, setDescription] = useState('');
  const [rulesText, setRulesText] = useState('');
  const [images, setImages] = useState<string[]>([]);
  const [imageUrlInput, setImageUrlInput] = useState('');
  const [yards, setYards] = useState([
    { name: 'Sân 1', sportId: sportOpts[0]?.id || 'sp-pickleball', hourlyPrice: 200000 },
  ]);
  const [busy, setBusy] = useState(false);

  const handleFileUpload = async (file?: File) => {
    if (!file) return;
    try {
      const mimeType = file.type || 'image/jpeg';
      const presign: any = await api.post('/media/presign', { mimeType });
      await fetch(presign.url, {
        method: presign.method || 'PUT',
        headers: presign.headers || { 'Content-Type': mimeType },
        body: file,
      });
      const done: any = await api.post(`/media/${presign.uploadId}/complete`);
      setImages((prev) => [...prev, done.url || presign.publicUrl]);
    } catch (err: any) {
      onError(err.message || 'Tải ảnh thất bại');
    }
  };

  return (
    <div className="grid lg:grid-cols-3 gap-6">
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          setBusy(true);
          try {
            await api.post('/owner/submissions', {
              submissionType: 'NEW_BRANCH',
              name: name.trim(),
              address: address.trim(),
              lat: Number(lat || 21.0285),
              lng: Number(lng || 105.8542),
              openingHour: Number(openingHour),
              closingHour: Number(closingHour),
              description: description.trim(),
              rules: rulesText
                .split(/\r?\n/)
                .map((s) => s.trim())
                .filter(Boolean),
              images,
              yards,
            });
            setName('');
            setAddress('');
            setDescription('');
            setImages([]);
            await onSuccess();
          } catch (err: any) {
            onError(err.message);
          } finally {
            setBusy(false);
          }
        }}
        className="lg:col-span-2 p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-5 text-xs"
      >
        <div>
          <h3 className="text-base font-bold text-slate-900 dark:text-white">
            Đăng ký cơ sở thể thao mới
          </h3>
          <p className="text-slate-500 mt-0.5">
            Điền đầy đủ thông tin cụm sân và bảng giá giờ để Admin phê duyệt lên sàn Anta.
          </p>
        </div>

        <div className="grid sm:grid-cols-2 gap-3.5">
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Tên cơ sở / cụm sân *
            </label>
            <input
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="VD: Pickleball Cầu Giấy Arena"
              className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 focus:outline-none focus:ring-2 focus:ring-brand-500"
            />
          </div>
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Địa chỉ đầy đủ *
            </label>
            <div className="relative">
              <MapPin className="w-3.5 h-3.5 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                required
                value={address}
                onChange={(e) => setAddress(e.target.value)}
                placeholder="Số nhà, đường, quận/huyện, thành phố"
                className="w-full pl-9 pr-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 focus:outline-none focus:ring-2 focus:ring-brand-500"
              />
            </div>
          </div>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Giờ mở cửa
            </label>
            <input
              type="number"
              min={0}
              max={23}
              value={openingHour}
              onChange={(e) => setOpeningHour(Number(e.target.value))}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums"
            />
          </div>
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Giờ đóng cửa
            </label>
            <input
              type="number"
              min={1}
              max={24}
              value={closingHour}
              onChange={(e) => setClosingHour(Number(e.target.value))}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums"
            />
          </div>
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Vĩ độ (Lat)
            </label>
            <input
              value={lat}
              onChange={(e) => setLat(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums"
            />
          </div>
          <div>
            <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
              Kinh độ (Lng)
            </label>
            <input
              value={lng}
              onChange={(e) => setLng(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums"
            />
          </div>
        </div>

        {/* Dynamic Yards */}
        <div className="space-y-2.5">
          <div className="flex items-center justify-between">
            <label className="font-semibold text-slate-700 dark:text-slate-300">
              Danh sách sân con *
            </label>
            <button
              type="button"
              onClick={() =>
                setYards((prev) => [
                  ...prev,
                  {
                    name: `Sân ${prev.length + 1}`,
                    sportId: sportOpts[0]?.id || 'sp-pickleball',
                    hourlyPrice: 200000,
                  },
                ])
              }
              className="inline-flex items-center gap-1 px-3 py-1.5 rounded-xl bg-brand-50 text-brand-700 dark:bg-brand-950 dark:text-brand-300 font-semibold hover:bg-brand-100 transition-colors"
            >
              <Plus className="w-3.5 h-3.5" /> Thêm sân
            </button>
          </div>
          {yards.map((y, idx) => (
            <div key={idx} className="grid grid-cols-12 gap-2 items-center">
              <input
                value={y.name}
                onChange={(e) =>
                  setYards((prev) =>
                    prev.map((item, i) => (i === idx ? { ...item, name: e.target.value } : item))
                  )
                }
                placeholder="Tên sân"
                className="col-span-5 px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950"
              />
              <select
                value={y.sportId}
                onChange={(e) =>
                  setYards((prev) =>
                    prev.map((item, i) => (i === idx ? { ...item, sportId: e.target.value } : item))
                  )
                }
                className="col-span-4 px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950"
              >
                {sportOpts.map((s) => (
                  <option key={s.id} value={s.id}>
                    {s.name}
                  </option>
                ))}
              </select>
              <input
                type="number"
                step={10000}
                value={y.hourlyPrice}
                onChange={(e) =>
                  setYards((prev) =>
                    prev.map((item, i) =>
                      i === idx ? { ...item, hourlyPrice: Number(e.target.value) } : item
                    )
                  )
                }
                className="col-span-2 px-2.5 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 tabular-nums"
              />
              <button
                type="button"
                disabled={yards.length <= 1}
                onClick={() => setYards((prev) => prev.filter((_, i) => i !== idx))}
                aria-label="Xóa sân"
                className="col-span-1 p-2 text-rose-500 hover:bg-rose-50 dark:hover:bg-rose-950/40 rounded-lg disabled:opacity-30 transition-colors"
              >
                <Trash2 className="w-4 h-4" />
              </button>
            </div>
          ))}
        </div>

        {/* Images */}
        <div className="space-y-2">
          <label className="block font-semibold text-slate-700 dark:text-slate-300">
            Hình ảnh cơ sở
          </label>
          <div className="flex flex-wrap gap-2">
            <label className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl border border-dashed border-slate-300 dark:border-slate-700 cursor-pointer hover:border-brand-500 hover:text-brand-600 font-semibold transition-colors">
              <Upload className="w-3.5 h-3.5" /> Tải ảnh lên Azure
              <input
                type="file"
                accept="image/jpeg,image/png,image/webp"
                className="hidden"
                onChange={(e) => handleFileUpload(e.target.files?.[0])}
              />
            </label>
            <input
              value={imageUrlInput}
              onChange={(e) => setImageUrlInput(e.target.value)}
              placeholder="Hoặc dán link ảnh https://..."
              className="flex-1 px-3.5 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950"
            />
            <button
              type="button"
              onClick={() => {
                if (imageUrlInput.startsWith('http')) {
                  setImages((p) => [...p, imageUrlInput.trim()]);
                  setImageUrlInput('');
                }
              }}
              className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 font-semibold transition-colors"
            >
              Thêm link
            </button>
          </div>
          {images.length > 0 && (
            <div className="flex flex-wrap gap-2.5 pt-1">
              {images.map((u, i) => (
                <div key={i} className="relative group">
                  <img
                    src={u}
                    alt="Ảnh sân"
                    className="w-16 h-16 object-cover rounded-xl border border-slate-200 dark:border-slate-700"
                  />
                  <button
                    type="button"
                    onClick={() => setImages((p) => p.filter((_, idx) => idx !== i))}
                    aria-label="Xóa ảnh"
                    className="absolute -top-1.5 -right-1.5 w-5 h-5 rounded-full bg-rose-600 text-white flex items-center justify-center shadow-xs"
                  >
                    <X className="w-3 h-3" />
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>

        <div>
          <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
            Mô tả cơ sở
          </label>
          <textarea
            rows={2}
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            className="w-full px-3.5 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950"
          />
        </div>

        <div>
          <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1.5">
            Nội quy sân (mỗi dòng 1 quy định)
          </label>
          <textarea
            rows={2}
            value={rulesText}
            onChange={(e) => setRulesText(e.target.value)}
            className="w-full px-3.5 py-2 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950"
          />
        </div>

        <button
          type="submit"
          disabled={busy}
          className="w-full py-2.5 rounded-xl bg-brand-600 hover:bg-brand-700 disabled:opacity-60 text-white font-semibold shadow-sm transition-colors"
        >
          {busy ? 'Đang gửi hồ sơ...' : 'Gửi hồ sơ chờ Admin phê duyệt'}
        </button>
      </form>

      {/* Submission History */}
      <div className="p-6 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card space-y-3 text-xs h-fit">
        <h3 className="text-sm font-bold text-slate-900 dark:text-white">
          Hồ sơ đã gửi ({submissions.length})
        </h3>
        {submissions.length === 0 ? (
          <p className="text-slate-400">Bạn chưa gửi hồ sơ đăng ký nào.</p>
        ) : (
          <div className="space-y-3">
            {submissions.map((s) => (
              <div
                key={s.id}
                className="p-3.5 rounded-xl bg-slate-50 dark:bg-slate-950 border border-slate-200/80 dark:border-slate-800 space-y-1.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <strong className="truncate text-slate-800 dark:text-slate-200">{s.name}</strong>
                  <StatusBadge status={s.status} />
                </div>
                <div className="text-slate-400 tabular-nums">
                  {s.yards?.length || 0} sân con · {formatDateTime(s.created_at)}
                </div>
                {s.review_note && (
                  <div className="p-2.5 rounded-lg bg-white dark:bg-slate-900 border border-slate-200/60 dark:border-slate-800 text-slate-500">
                    Admin: {s.review_note}
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
