import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import {
  ArrowLeft,
  Eye,
  EyeOff,
  ShieldCheck,
  CalendarCheck2,
  Sparkles,
  CheckCircle2,
  LockKeyhole,
} from 'lucide-react';
import { ThemeToggle } from './ThemeToggle';

export function LoginView({
  roleType,
  onLogin,
}: {
  roleType: 'admin' | 'owner';
  onLogin: (identifier: string, password: string) => Promise<void>;
}) {
  const isAdmin = roleType === 'admin';
  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [showPw, setShowPw] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const demoEmail = isAdmin ? 'admin@anta.vn' : 'owner@anta.vn';
  const demoPass = 'anta123456';

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      await onLogin(identifier.trim(), password);
    } catch (err: any) {
      setError(err.message || 'Đăng nhập thất bại');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen flex flex-col lg:flex-row bg-slate-50 dark:bg-slate-950">
      {/* Left Hero Panel */}
      <div className="lg:w-[48%] relative overflow-hidden bg-slate-950 text-white p-8 lg:p-14 flex flex-col justify-between border-b lg:border-b-0 lg:border-r border-slate-800">
        <div
          className="absolute inset-0 opacity-20 pointer-events-none"
          style={{
            backgroundImage:
              'radial-gradient(circle at 20% 20%, rgba(16, 185, 129, 0.35), transparent 50%), radial-gradient(circle at 85% 80%, rgba(5, 150, 105, 0.25), transparent 50%)',
          }}
        />
        <div
          className="absolute inset-0 opacity-[0.04] pointer-events-none"
          style={{
            backgroundImage:
              'linear-gradient(to right, #ffffff 1px, transparent 1px), linear-gradient(to bottom, #ffffff 1px, transparent 1px)',
            backgroundSize: '36px 36px',
          }}
        />

        <div className="relative z-10 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-xl bg-gradient-to-br from-brand-500 to-emerald-400 flex items-center justify-center shadow-lg shadow-brand-500/25">
              {isAdmin ? (
                <ShieldCheck className="w-5 h-5 text-white" />
              ) : (
                <CalendarCheck2 className="w-5 h-5 text-white" />
              )}
            </div>
            <div>
              <div className="text-[11px] uppercase tracking-widest text-brand-400 font-bold">
                Anta Sports Platform
              </div>
              <div className="font-bold text-base text-white">
                {isAdmin ? 'Quản Trị Hệ Thống' : 'Kênh Đối Tác Chủ Sân'}
              </div>
            </div>
          </div>

          <Link
            to="/portal"
            className="inline-flex items-center gap-1.5 text-xs font-semibold text-slate-300 hover:text-white bg-white/10 hover:bg-white/15 border border-white/10 px-3.5 py-2 rounded-xl transition-colors"
          >
            <ArrowLeft className="w-3.5 h-3.5" /> Cổng chọn web
          </Link>
        </div>

        <div className="relative z-10 my-12 max-w-lg space-y-6">
          <span className="inline-flex items-center gap-2 px-3 py-1 rounded-full text-xs font-semibold bg-brand-500/15 text-brand-300 border border-brand-500/30">
            <Sparkles className="w-3.5 h-3.5" /> Microservices Gateway Connected
          </span>
          <h1 className="text-3xl lg:text-4xl font-extrabold tracking-tight leading-[1.18] text-white">
            {isAdmin
              ? 'Giám sát toàn sàn, phân quyền & đối soát minh bạch.'
              : 'Điều phối lịch sân trực quan, tối ưu công suất từng giờ.'}
          </h1>
          <p className="text-slate-300 text-sm lg:text-base leading-relaxed">
            {isAdmin
              ? 'Quản trị tập trung hồ sơ đăng ký sân mới, tài khoản đối tác, giao dịch thanh toán, hoàn tiền và nhật ký kiểm toán.'
              : 'Đồng bộ lịch đặt từ ứng dụng Anta theo thời gian thực, khóa khung giờ bảo trì và xác nhận đơn chỉ với một chạm.'}
          </p>

          <ul className="space-y-3 pt-2 text-sm text-slate-200">
            {(isAdmin
              ? [
                  'Thống kê doanh thu & cảnh báo giao dịch real-time qua BFF Aggregator',
                  'Phê duyệt hồ sơ cơ sở mới & cấp quyền chủ sân tức thì',
                  'Xử lý hoàn tiền thủ công & đối soát tiền đến muộn',
                ]
              : [
                  'Lưới lịch sân trực quan theo từng môn thể thao và khung giờ',
                  'Khóa khung giờ bảo trì hoặc sự kiện nội bộ linh hoạt',
                  'Gửi hồ sơ đăng ký cơ sở mới & tải ảnh lên Azure Storage',
                ]
            ).map((pt) => (
              <li key={pt} className="flex items-start gap-2.5">
                <CheckCircle2 className="w-4 h-4 text-brand-400 shrink-0 mt-0.5" />
                <span>{pt}</span>
              </li>
            ))}
          </ul>
        </div>

        <div className="relative z-10 flex items-center justify-between text-xs text-slate-400 pt-4 border-t border-slate-800/80">
          <span>Anta Sports Microservices</span>
          <span className="font-mono text-slate-500">API Gateway (:8080)</span>
        </div>
      </div>

      {/* Right Login Form */}
      <div className="flex-1 flex flex-col justify-between p-6 lg:p-14">
        <div className="flex justify-end">
          <ThemeToggle />
        </div>

        <div className="w-full max-w-md mx-auto my-auto space-y-7 animate-fadeIn">
          <div className="space-y-2">
            <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs font-bold uppercase tracking-wider bg-brand-50 text-brand-700 ring-1 ring-inset ring-brand-600/20 dark:bg-brand-950/80 dark:text-brand-300 dark:ring-brand-500/30">
              {isAdmin ? 'System Admin' : 'Venue Owner'}
            </span>
            <h2 className="text-2xl sm:text-3xl font-extrabold text-slate-900 dark:text-white">
              {isAdmin ? 'Đăng nhập quản trị' : 'Đăng nhập kênh chủ sân'}
            </h2>
            <p className="text-sm text-slate-500 dark:text-slate-400">
              {isAdmin
                ? 'Sử dụng tài khoản có quyền admin trên hệ thống.'
                : 'Dùng tài khoản Anta để quản lý sân hoặc đăng ký cơ sở mới.'}
            </p>
          </div>

          <form onSubmit={handleSubmit} className="space-y-4">
            <div>
              <label
                htmlFor="login-identifier"
                className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1.5"
              >
                Email hoặc số điện thoại
              </label>
              <input
                id="login-identifier"
                type="text"
                required
                value={identifier}
                onChange={(e) => setIdentifier(e.target.value)}
                placeholder={demoEmail}
                autoComplete="username"
                className="w-full px-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 text-sm text-slate-900 dark:text-white placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-brand-500 focus:border-brand-500 transition-colors"
              />
            </div>

            <div>
              <label
                htmlFor="login-password"
                className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1.5"
              >
                Mật khẩu
              </label>
              <div className="relative">
                <input
                  id="login-password"
                  type={showPw ? 'text' : 'password'}
                  required
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="••••••••"
                  autoComplete="current-password"
                  className="w-full px-3.5 py-2.5 pr-11 rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 text-sm text-slate-900 dark:text-white placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-brand-500 focus:border-brand-500 transition-colors"
                />
                <button
                  type="button"
                  onClick={() => setShowPw((s) => !s)}
                  aria-label={showPw ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                  className="absolute right-3 top-1/2 -translate-y-1/2 p-1 rounded-lg text-slate-400 hover:text-slate-600 dark:hover:text-slate-200 transition-colors"
                >
                  {showPw ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                </button>
              </div>
            </div>

            {error && (
              <div
                role="alert"
                className="p-3.5 rounded-xl bg-rose-50 dark:bg-rose-950/60 border border-rose-200 dark:border-rose-800/80 text-xs font-medium text-rose-700 dark:text-rose-300"
              >
                {error}
              </div>
            )}

            <button
              type="submit"
              disabled={loading}
              className="w-full py-2.5 px-4 rounded-xl bg-brand-600 hover:bg-brand-700 active:bg-brand-800 disabled:opacity-60 text-white font-semibold text-sm shadow-sm shadow-brand-600/20 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-500 focus-visible:ring-offset-2 dark:focus-visible:ring-offset-slate-950"
            >
              {loading ? 'Đang xác thực...' : isAdmin ? 'Đăng nhập Quản trị' : 'Vào Kênh Chủ Sân'}
            </button>
          </form>

          <div className="p-4 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 shadow-card flex items-center justify-between gap-3">
            <div className="text-xs min-w-0">
              <div className="font-semibold text-slate-800 dark:text-slate-200">
                Tài khoản trải nghiệm nhanh
              </div>
              <div className="text-slate-500 dark:text-slate-400 font-mono mt-0.5 truncate tabular-nums">
                {demoEmail} · {demoPass}
              </div>
            </div>
            <button
              type="button"
              onClick={() => {
                setIdentifier(demoEmail);
                setPassword(demoPass);
              }}
              className="px-3.5 py-2 rounded-xl text-xs font-semibold bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 hover:border-brand-500 hover:text-brand-600 dark:hover:text-brand-400 text-slate-700 dark:text-slate-200 transition-colors shrink-0"
            >
              Điền nhanh
            </button>
          </div>
        </div>

        <div className="flex items-center justify-center gap-1.5 text-xs text-slate-400">
          <LockKeyhole className="w-3.5 h-3.5" />
          <span>Bảo mật phiên đăng nhập qua JWT &amp; Refresh Token</span>
        </div>
      </div>
    </div>
  );
}
