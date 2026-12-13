import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import {
  ShieldCheck,
  CalendarCheck2,
  ArrowRight,
  Server,
  Activity,
  Layers,
  CheckCircle2,
  Cpu,
} from 'lucide-react';
import { ThemeToggle } from '../components/ThemeToggle';

export function PortalLanding() {
  const [gatewayInfo, setGatewayInfo] = useState<any>(null);
  const [online, setOnline] = useState<boolean | null>(null);

  useEffect(() => {
    axios
      .get('/api/v1/gateway/info')
      .then((res) => {
        setGatewayInfo(res.data);
        setOnline(true);
      })
      .catch(() => setOnline(false));
  }, []);

  const services = gatewayInfo?.registeredServices
    ? Object.entries(gatewayInfo.registeredServices)
    : [];

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 dark:bg-slate-950">
      {/* Top Navbar */}
      <header className="sticky top-0 z-20 backdrop-blur-md bg-white/85 dark:bg-slate-950/85 border-b border-slate-200/80 dark:border-slate-800">
        <div className="max-w-6xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-xl bg-gradient-to-br from-brand-500 to-emerald-500 flex items-center justify-center text-white font-extrabold shadow-sm shadow-brand-500/25">
              A
            </div>
            <div className="flex items-center gap-2.5">
              <span className="font-extrabold text-lg tracking-tight text-slate-900 dark:text-white">
                Anta Sports
              </span>
              <span className="hidden sm:inline-block px-2.5 py-0.5 rounded-full text-[11px] font-bold uppercase tracking-wider bg-brand-50 text-brand-700 ring-1 ring-inset ring-brand-600/20 dark:bg-brand-950 dark:text-brand-300 dark:ring-brand-500/30">
                Web Portal
              </span>
            </div>
          </div>

          <div className="flex items-center gap-2.5">
            <div className="hidden md:flex items-center gap-2 px-3 py-1.5 rounded-xl text-xs bg-slate-100/90 dark:bg-slate-900 border border-slate-200/80 dark:border-slate-800">
              <span
                className={`w-2 h-2 rounded-full ${
                  online === true
                    ? 'bg-emerald-500 animate-pulse'
                    : online === false
                    ? 'bg-rose-500'
                    : 'bg-amber-400'
                }`}
              />
              <span className="text-slate-500 dark:text-slate-400">Gateway:</span>
              <code className="font-mono font-semibold text-slate-800 dark:text-slate-200 tabular-nums">
                {online === true ? 'ONLINE (:8080)' : online === false ? 'OFFLINE' : 'Checking...'}
              </code>
            </div>
            <ThemeToggle />
          </div>
        </div>
      </header>

      {/* Main Hero */}
      <main className="flex-1 max-w-6xl w-full mx-auto px-4 sm:px-6 py-10 lg:py-16 space-y-10">
        <div className="max-w-2xl space-y-4">
          <div className="inline-flex items-center gap-2 px-3 py-1 rounded-full text-xs font-semibold bg-brand-50 text-brand-700 ring-1 ring-inset ring-brand-600/20 dark:bg-brand-950/80 dark:text-brand-300 dark:ring-brand-500/30">
            <Layers className="w-3.5 h-3.5" /> Nền tảng đặt sân thể thao đa chi nhánh
          </div>
          <h1 className="text-3xl sm:text-4xl lg:text-5xl font-extrabold tracking-tight text-slate-900 dark:text-white leading-[1.15]">
            Cổng vận hành &amp; quản trị tập trung{' '}
            <span className="text-brand-600 dark:text-brand-400">Anta Sports</span>
          </h1>
          <p className="text-base sm:text-lg text-slate-600 dark:text-slate-400 leading-relaxed">
            Chọn phân hệ làm việc phù hợp với vai trò của bạn. Toàn bộ dữ liệu được đồng bộ trực tiếp với cụm Microservices qua API Gateway.
          </p>
        </div>

        {/* Portal Cards */}
        <div className="grid md:grid-cols-2 gap-6">
          {/* Owner Portal */}
          <Link
            to="/owner"
            className="group relative rounded-3xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 p-7 sm:p-8 shadow-card hover:shadow-card-hover hover:border-brand-500/60 transition-all flex flex-col justify-between"
          >
            <div className="space-y-5">
              <div className="flex items-center justify-between">
                <div className="w-12 h-12 rounded-2xl bg-emerald-50 dark:bg-emerald-950/70 text-emerald-600 dark:text-emerald-400 flex items-center justify-center ring-1 ring-inset ring-emerald-500/20">
                  <CalendarCheck2 className="w-6 h-6" />
                </div>
                <span className="px-3 py-1 rounded-full text-xs font-bold bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-600/20 dark:bg-emerald-950 dark:text-emerald-300 dark:ring-emerald-500/30">
                  Branch Owner
                </span>
              </div>
              <div>
                <h2 className="text-2xl font-bold text-slate-900 dark:text-white group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  Kênh Chủ Sân
                </h2>
                <p className="mt-2 text-sm text-slate-600 dark:text-slate-400 leading-relaxed">
                  Dành cho chủ cơ sở và quản lý chi nhánh: theo dõi lưới lịch sân theo ngày, khóa giờ bảo trì, duyệt đơn đặt và đăng ký mở thêm sân mới.
                </p>
              </div>
              <div className="grid sm:grid-cols-2 gap-2.5 pt-2 text-xs text-slate-600 dark:text-slate-300">
                {[
                  'Lưới lịch sân trực quan',
                  'Khóa khung giờ bảo trì',
                  'Duyệt / từ chối đơn đặt',
                  'Đăng ký cơ sở & sân con',
                ].map((f) => (
                  <div key={f} className="flex items-center gap-2">
                    <CheckCircle2 className="w-4 h-4 text-emerald-500 shrink-0" />
                    <span>{f}</span>
                  </div>
                ))}
              </div>
            </div>

            <div className="mt-8 pt-5 border-t border-slate-100 dark:border-slate-800 flex items-center justify-between text-sm font-bold text-brand-600 dark:text-brand-400">
              <span>Truy cập Kênh Chủ Sân</span>
              <ArrowRight className="w-4 h-4 group-hover:translate-x-1 transition-transform" />
            </div>
          </Link>

          {/* Admin Portal */}
          <Link
            to="/admin"
            className="group relative rounded-3xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 p-7 sm:p-8 shadow-card hover:shadow-card-hover hover:border-brand-500/60 transition-all flex flex-col justify-between"
          >
            <div className="space-y-5">
              <div className="flex items-center justify-between">
                <div className="w-12 h-12 rounded-2xl bg-sky-50 dark:bg-sky-950/70 text-sky-600 dark:text-sky-400 flex items-center justify-center ring-1 ring-inset ring-sky-500/20">
                  <ShieldCheck className="w-6 h-6" />
                </div>
                <span className="px-3 py-1 rounded-full text-xs font-bold bg-sky-50 text-sky-700 ring-1 ring-inset ring-sky-600/20 dark:bg-sky-950 dark:text-sky-300 dark:ring-sky-500/30">
                  System Admin
                </span>
              </div>
              <div>
                <h2 className="text-2xl font-bold text-slate-900 dark:text-white group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  Quản Trị Hệ Thống
                </h2>
                <p className="mt-2 text-sm text-slate-600 dark:text-slate-400 leading-relaxed">
                  Dành cho quản trị viên toàn sàn: kiểm duyệt hồ sơ cơ sở mới, phân quyền tài khoản, đối soát thanh toán, hoàn tiền và xem nhật ký hệ thống.
                </p>
              </div>
              <div className="grid sm:grid-cols-2 gap-2.5 pt-2 text-xs text-slate-600 dark:text-slate-300">
                {[
                  'Dashboard số liệu toàn sàn',
                  'Kiểm duyệt hồ sơ sân mới',
                  'Phân quyền RBAC chi nhánh',
                  'Đối soát hoàn tiền & Audit',
                ].map((f) => (
                  <div key={f} className="flex items-center gap-2">
                    <CheckCircle2 className="w-4 h-4 text-sky-500 shrink-0" />
                    <span>{f}</span>
                  </div>
                ))}
              </div>
            </div>

            <div className="mt-8 pt-5 border-t border-slate-100 dark:border-slate-800 flex items-center justify-between text-sm font-bold text-brand-600 dark:text-brand-400">
              <span>Truy cập Quản Trị Hệ Thống</span>
              <ArrowRight className="w-4 h-4 group-hover:translate-x-1 transition-transform" />
            </div>
          </Link>
        </div>

        {/* Live Microservices Cluster Status */}
        <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200/90 dark:border-slate-800 p-6 shadow-card">
          <div className="flex flex-wrap items-center justify-between gap-4 mb-4">
            <div className="flex items-center gap-3">
              <div className="w-9 h-9 rounded-xl bg-slate-100 dark:bg-slate-800 flex items-center justify-center text-brand-600 dark:text-brand-400">
                <Server className="w-5 h-5" />
              </div>
              <div>
                <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                  Trạng thái cụm Microservices (Service Discovery)
                </h3>
                <p className="text-xs text-slate-500">
                  {gatewayInfo?.serviceRegistry || 'Netflix Eureka (:8761) · API Gateway (:8080)'}
                </p>
              </div>
            </div>
            <span className="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-semibold bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300">
              <Activity className="w-3.5 h-3.5 text-emerald-500" />
              {services.length > 0 ? `${services.length} dịch vụ đang chạy` : 'Chờ kết nối Gateway'}
            </span>
          </div>

          {services.length > 0 ? (
            <div className="grid sm:grid-cols-2 lg:grid-cols-4 gap-3">
              {services.map(([name, urls]: [string, any]) => (
                <div
                  key={name}
                  className="p-3.5 rounded-xl bg-slate-50 dark:bg-slate-950 border border-slate-200/80 dark:border-slate-800 hover:border-brand-500/40 transition-colors"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-800 dark:text-slate-200 truncate">
                      <Cpu className="w-3.5 h-3.5 text-brand-500 shrink-0" />
                      {name}
                    </span>
                    <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-600/20 dark:bg-emerald-950 dark:text-emerald-300 shrink-0">
                      {Array.isArray(urls) ? `${urls.length} inst` : 'UP'}
                    </span>
                  </div>
                  <div className="mt-1.5 text-[11px] font-mono text-slate-500 truncate tabular-nums">
                    {Array.isArray(urls) ? urls.join(', ') : String(urls)}
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <div className="text-xs text-slate-500 bg-slate-50 dark:bg-slate-950 rounded-xl p-4 border border-dashed border-slate-200 dark:border-slate-800">
              Khởi động cụm Microservices (<code className="font-mono text-slate-700 dark:text-slate-300">docker compose up -d</code> hoặc{' '}
              <code className="font-mono text-slate-700 dark:text-slate-300">start-all-services.bat</code>) để xem danh sách các service instance trực tiếp tại đây.
            </div>
          )}
        </div>
      </main>
    </div>
  );
}
