import React from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { PortalLanding } from './pages/PortalLanding';
import { AdminPortal } from './pages/admin/AdminPortal';
import { OwnerPortal } from './pages/owner/OwnerPortal';

export default function App() {
  return (
    <Routes>
      <Route path="/" element={<PortalLanding />} />
      <Route path="/portal/*" element={<PortalLanding />} />
      <Route path="/admin/*" element={<AdminPortal />} />
      <Route path="/owner/*" element={<OwnerPortal />} />
      <Route path="*" element={<Navigate to="/portal" replace />} />
    </Routes>
  );
}
